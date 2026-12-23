package app.getoff

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertisingSet
import android.bluetooth.le.AdvertisingSetCallback
import android.bluetooth.le.AdvertisingSetParameters
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.ParcelUuid
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.YearMonth
import java.util.UUID

// Celus cercanos sin conectarse: cada uno anuncia por Bluetooth lo suyo y escucha lo de los demás.
// Un anuncio lleva 16 bytes, disfrazados de UUID de servicio: es lo único que también puede anunciar y leer un iPhone,
// y no hace falta un número de fabricante. Como no entra todo, los datos van en varios anuncios que se turnan.
//
//   0F F5 | tipo y extra (4 + 4 bits) | quién (4) | datos (9)
//
// ponytail: los ids viajan sin cifrar, solo con IRL abierto o un switch off en curso. El grupo va como huella: su id,
// que es lo que deja entrar, no se ve. Cifrar con el id del grupo si alguna vez viaja algo más que puntos.

sealed interface Msg { val by: String }
/** Con IRL abierto: mis totales en un grupo (`tag` 0: no tengo ninguno). `month`: de 1 a 12, para no mezclar meses. */
data class Stand(override val by: String, val tag: Int, val month: Int, val groupTotal: Int, val groupMonth: Int, val monthTotal: Int) : Msg
/** Un pedazo de mi nombre: `total` bytes en partes de 8. */
data class NamePart(override val by: String, val index: Int, val total: Int, val bytes: List<Byte>) : Msg
/** Estoy en este switch off. Alcanza solo para que alguien se sume: es lo que queda anunciándose con el celu bloqueado. */
data class InSession(override val by: String, val sid: String, val tag: Int, val fromMin: Int, val closing: Boolean, val guest: Boolean) : Msg
/** Quién más está en mi switch off. `sid8`: el primer byte de su id. */
data class With(override val by: String, val sid8: Int, val id: String, val guest: Boolean) : Msg
/** Cerré: cómo me fue y mis totales. */
data class Done(override val by: String, val sid8: Int, val bestMin: Int, val guest: Boolean, val groupTotal: Int, val groupMonth: Int, val monthTotal: Int) : Msg
/** «Ahora no». */
data class Declined(override val by: String, val sid: String) : Msg

private const val MAGIC: Short = 0x0FF5
private fun String.bits() = toLongOrNull(16)?.toInt() ?: 0 // ids de 8 dígitos hexa; uno raro, llegado por QR, no rompe nada
private fun Int.id() = "%08x".format(this)
internal fun sid8(sid: String) = sid.bits() ushr 24

/** Huella de un grupo: quien ya lo tiene la reconoce; los demás no pueden entrar con ella. 0: sin grupo. */
fun groupTag(group: String): Int = if (group.isEmpty()) 0 else
    MessageDigest.getInstance("SHA-256").digest("off:$group".toByteArray()).let { ((it[0].toInt() and 0xFF) shl 16) or ((it[1].toInt() and 0xFF) shl 8) or (it[2].toInt() and 0xFF) }.coerceAtLeast(1)

private fun ByteBuffer.put24(n: Int) = put((n ushr 16).toByte()).putShort(n.toShort())
private fun ByteBuffer.put16(n: Int) = putShort(n.coerceIn(0, 0xFFFF).toShort())
private val ByteBuffer.u8 get() = get().toInt() and 0xFF
private val ByteBuffer.u16 get() = short.toInt() and 0xFFFF
private val ByteBuffer.u24 get() = (u8 shl 16) or u16

fun Msg.toUuid(): UUID {
    val b = ByteBuffer.allocate(16)
    fun head(kind: Int, extra: Int = 0) = b.putShort(MAGIC).put(((kind shl 4) or extra).toByte()).putInt(by.bits())
    when (this) {
        is Stand -> head(1, month).put24(tag).put16(groupTotal).put16(groupMonth).put16(monthTotal)
        is NamePart -> head(2, index).put(total.toByte()).put(bytes.toByteArray())
        is InSession -> head(3, (if (closing) 1 else 0) + (if (guest) 2 else 0)).putInt(sid.bits()).put24(tag).putShort(fromMin.toShort())
        is With -> head(4, if (guest) 1 else 0).put(sid8.toByte()).putInt(id.bits())
        is Done -> head(5, if (guest) 1 else 0).put(sid8.toByte()).put16(bestMin).put16(groupTotal).put16(groupMonth).put16(monthTotal)
        is Declined -> head(6).putInt(sid.bits())
    }
    b.rewind()
    return UUID(b.long, b.long)
}

/** Null si no es de off. */
fun msg(u: UUID): Msg? {
    val b = ByteBuffer.allocate(16).putLong(u.mostSignificantBits).putLong(u.leastSignificantBits).apply { rewind() }
    if (b.short != MAGIC) return null
    val head = b.u8
    val extra = head and 0xF
    val by = b.int.id()
    return when (head ushr 4) {
        1 -> Stand(by, b.u24, extra, b.u16, b.u16, b.u16)
        2 -> b.u8.let { total ->
            val n = (total - extra * 8).coerceIn(0, 8)
            if (n == 0) null else NamePart(by, extra, total, ByteArray(n).also(b::get).toList())
        }
        3 -> InSession(by, b.int.id(), b.u24, b.u16, extra and 1 != 0, extra and 2 != 0)
        4 -> With(by, b.u8, b.int.id(), extra == 1)
        5 -> Done(by, b.u8, b.u16, extra == 1, b.u16, b.u16, b.u16)
        6 -> Declined(by, b.int.id())
        else -> null
    }
}

fun nameParts(by: String, name: String): List<Msg> = cleanName(name).toByteArray().toList().let { all ->
    all.chunked(8).take(16).mapIndexed { i, p -> NamePart(by, i, all.size, p) }
}

/** Mis totales de este mes, uno por grupo. */
fun stands(book: IrlBook, me: String, groups: List<Group>, month: YearMonth): List<Msg> {
    val total = book.mine(Scope(month = month), me)
    return groups.map { Stand(me, groupTag(it.id), month.monthValue, book.mine(Scope(it.id), me), book.mine(Scope(it.id, month), me), total) }
        .ifEmpty { listOf(Stand(me, 0, month.monthValue, 0, 0, total)) }
}

fun Active.announce(me: String, closing: Boolean = false) = InSession(me, id, groupTag(group?.id.orEmpty()), (from / 60_000).toInt() and 0xFFFF, closing, guest)

fun done(by: String, sid: String, p: Player) = Done(by, sid8(sid), p.bestMin ?: 0, p.guest, p.groupTotal, p.groupMonth, p.monthTotal)

/** Del comienzo viajan solo los últimos 16 bits en minutos (45 días). Un reloj apenas adelantado cuenta como ahora. */
fun fromMinutes(low: Int, now: Long): Long {
    val nowMin = now / 60_000
    val ago = ((nowMin - low) and 0xFFFF).let { if (it > 0xFFFF - 60) 0 else it }
    return (nowMin - ago) * 60_000
}

/** Lo que se sabe de un celu cercano, armado con sus anuncios. */
data class Peer(
    val id: String, val name: String = "",
    val stands: Map<Int, Stand> = emptyMap(),
    val session: InSession? = null,
    val with: Map<String, Boolean> = emptyMap(), // con quién está, y si es visita
    val done: Done? = null,
    val declined: String? = null,
    private val parts: Map<Int, NamePart> = emptyMap(),
) {
    /** Está jugando otro switch off, no disponible. */
    val busy get() = session?.closing == false
    /** Su cierre de este switch off, si ya lo hizo. */
    fun doneIn(sid: String) = done?.takeIf { session?.sid == sid && session.closing && it.sid8 == sid8(sid) }

    fun hear(m: Msg): Peer = when (m) {
        // Solo se anuncia fuera de un switch off: si estaba en uno, ya no.
        is Stand -> copy(stands = stands.filterValues { it.month == m.month } + (m.tag to m), session = session?.takeIf { it.closing })
        is NamePart -> {
            val all = parts.filterValues { it.total == m.total } + (m.index to m)
            val bytes = all.toSortedMap().values.flatMap { it.bytes }
            copy(parts = all, name = if (bytes.size == m.total) cleanName(String(bytes.toByteArray())) else name)
        }
        is InSession -> if (m.sid == session?.sid) copy(session = m) else copy(session = m, with = emptyMap(), done = null)
        is With -> if (session?.let { sid8(it.sid) } == m.sid8) copy(with = with + (m.id to m.guest)) else this
        is Done -> copy(done = m)
        is Declined -> copy(declined = m.sid)
    }
}

// ---------- Lo que se hace con lo escuchado ----------

/** Actualiza los rankings y los nombres con los celus cercanos. Devuelve el mismo libro si no hay nada nuevo. */
fun IrlBook.meet(peers: Collection<Peer>, me: String, groups: List<Group>, now: Long): IrlBook {
    val month = monthOf(now)
    val tags = groups.associateBy { groupTag(it.id) }
    return peers.filter { it.id != me }.fold(this) { book, p ->
        val mine = p.stands.values.mapNotNull { s -> tags[s.tag]?.let { it to s } }
        if (mine.isEmpty() && p.id !in book.people) return@fold book // nadie que conozca
        val known = book.people[p.id]
        val name = p.name.ifEmpty { known?.name ?: return@fold book } // todavía no llegó cómo se llama
        val st = book.standings.toMutableMap()
        fun put(scope: Scope, n: Int) {
            val row = st[scope].orEmpty()
            if (n > (row[p.id] ?: -1)) st[scope] = row + (p.id to n)
        }
        mine.forEach { (g, s) ->
            put(Scope(g.id), s.groupTotal)
            if (s.month == month.monthValue) put(Scope(g.id, month), s.groupMonth)
        }
        p.stands.values.filter { it.month == month.monthValue }.maxOfOrNull { it.monthTotal }?.let { put(Scope(month = month), it) }
        // «Visto» se guarda por día: sin esto se escribiría todo a cada segundo.
        val fresh = known != null && known.name == name && now - known.seen < 3_600_000L
        val next = book.copy(standings = st, people = if (fresh) book.people else book.people + (p.id to Person(name, now)))
        if (next == book) book else next
    }
}

/** Quiénes están en mi switch off y cómo le fue a quien ya cerró. Devuelve el mismo si no hay nada nuevo. */
fun Active.hear(peers: Collection<Peer>, me: String, people: Map<String, Person>): Active {
    val gone = peers.filter { it.declined == id }.map { it.id }.toSet()
    val here = peers.filter { it.id != me && it.session?.sid == id }
    val kept = players.filter { it.bestMin != null || it.id !in gone || here.any { p -> p.id == it.id } }
    val next = here.fold(kept) { list, p ->
        val old = list.firstOrNull { it.id == p.id }
        val name = p.name.ifEmpty { old?.name.orEmpty() }.ifEmpty { people[p.id]?.name.orEmpty() }
        val new = p.doneIn(id)?.player(name) ?: (old ?: Player(p.id, name)).copy(name = name, guest = p.session!!.guest)
        if (old == null) list + new else list.map { if (it.id == p.id) new else it }
    }
    return if (next == players) this else copy(players = next)
}

private fun Done.player(name: String) = Player(by, name, bestMin, guest, groupTotal, groupMonth, monthTotal)

/** Cierres que llegaron tarde de switch offs que ya tengo anotados. */
fun IrlBook.late(peers: Collection<Peer>, me: String): IrlBook = peers.filter { it.id != me }.fold(this) { book, p ->
    val s = p.session?.sid?.let { sid -> book.log.firstOrNull { it.id == sid } } ?: return@fold book
    val d = p.doneIn(s.id) ?: return@fold book
    val old = s.players.firstOrNull { it.id == p.id }
    if (old?.bestMin != null && old.monthTotal >= d.monthTotal) return@fold book
    book.add(s.copy(players = listOf(d.player(p.name.ifEmpty { old?.name ?: book.people[p.id]?.name.orEmpty() }))), me)
}

/** Un switch off cerca al que puedo sumarme. `group` null: sin grupo. */
data class Offer(val id: String, val group: Group?, val from: Long, val players: List<Player>)

/** Aparece solo si es de un grupo mío o, sin grupo, si está alguien que ya conozco. A los demás se entra con el QR. */
fun offer(peers: Collection<Peer>, me: String, groups: List<Group>, people: Map<String, Person>, skip: Set<String>, now: Long): Offer? {
    val open = peers.filter { it.id != me && it.session?.closing == false && it.session.sid !in skip }
    val host = open.firstOrNull { p ->
        if (p.session!!.tag == 0) p.id in people else groups.any { groupTag(it.id) == p.session.tag }
    } ?: return null
    val s = host.session!!
    val inside = open.filter { it.session!!.sid == s.sid }
    val names = peers.associate { it.id to it.name }
    val ids = inside.associate { it.id to it.session!!.guest } + inside.flatMap { it.with.entries }.associate { it.key to it.value }
    return Offer(s.sid, groups.firstOrNull { groupTag(it.id) == s.tag }, fromMinutes(s.fromMin, now),
        ids.filterKeys { it != me }.map { (id, guest) -> Player(id, names[id].orEmpty().ifEmpty { people[id]?.name.orEmpty() }, guest = guest) })
}

// ---------- Radio ----------

private const val TAG = "OffAir"
private const val FORGET_MS = 12_000L // sin escucharlo este rato, ya no está cerca

/** Desde Android 12 alcanza con esto. Antes pediría ubicación: ahí queda el QR (salvo en la versión de prueba). */
val AIR_PERMISSIONS: Array<String> = if (Build.VERSION.SDK_INT >= 31) arrayOf(Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_SCAN)
    else NEAR_OLD_PERMISSIONS

fun airAllowed(ctx: Context) = AIR_PERMISSIONS.isNotEmpty() && AIR_PERMISSIONS.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** Anuncia y escucha. Lo mueve [tick] desde la pantalla de IRL, en el hilo principal: sin pantalla, no hay radio. */
@SuppressLint("MissingPermission")
object Air {
    /** Quiénes están cerca. Cambia recién en cada [tick]. */
    var peers by mutableStateOf<Map<String, Peer>>(emptyMap()); private set
    /** Qué falta prender, o null si está andando. */
    var missing by mutableStateOf<String?>(null); private set

    private val heard = mutableMapOf<String, Peer>()
    private val at = mutableMapOf<String, Long>()
    private var scanning = false
    private var scanner: android.bluetooth.le.BluetoothLeScanner? = null
    private var retryAt = 0L
    private var starting = false
    private var set: AdvertisingSet? = null
    private var shown: UUID? = null
    private var wanted: UUID? = null
    private var turn = 0

    private fun adapter(ctx: Context) = ctx.getSystemService(BluetoothManager::class.java)?.adapter

    private val onHeard = object : ScanCallback() {
        override fun onScanResult(type: Int, r: ScanResult) {
            r.scanRecord?.serviceUuids?.forEach { u ->
                val m = msg(u.uuid) ?: return@forEach
                if (m.by !in heard) Log.d(TAG, "apareció ${m.by}, ${r.rssi} dBm")
                heard[m.by] = (heard[m.by] ?: Peer(m.by)).hear(m)
                at[m.by] = SystemClock.elapsedRealtime()
            }
        }
        override fun onScanFailed(code: Int) {
            Log.w(TAG, "no pudo escuchar: error $code")
            scanning = false
            retryAt = SystemClock.elapsedRealtime() + 10_000 // Android corta a quien arranca muchas veces seguidas
        }
    }

    private val onSet = object : AdvertisingSetCallback() {
        override fun onAdvertisingSetStarted(s: AdvertisingSet?, power: Int, status: Int) {
            starting = false
            if (status != ADVERTISE_SUCCESS) { Log.w(TAG, "no pudo anunciar: error $status"); shown = null }
            else if (wanted == null) stopAdvertising() // se cerró mientras arrancaba
            else set = s
        }
        override fun onAdvertisingDataSet(s: AdvertisingSet?, status: Int) {
            if (status != ADVERTISE_SUCCESS) Log.w(TAG, "no pudo cambiar el anuncio: error $status")
        }
    }
    private var advertiser: android.bluetooth.le.BluetoothLeAdvertiser? = null
    private fun stopAdvertising() { runCatching { advertiser?.stopAdvertisingSet(onSet) }; set = null; shown = null }

    private fun data(u: UUID) = AdvertiseData.Builder().addServiceUuid(ParcelUuid(u)).build()

    private fun show(ctx: Context, u: UUID) {
        wanted = u
        val s = set
        if (u == shown || starting) return
        if (s != null) { runCatching { s.setAdvertisingData(data(u)) }.onSuccess { shown = u }.onFailure { set = null }; return }
        advertiser = adapter(ctx)?.bluetoothLeAdvertiser ?: return
        starting = true
        shown = u
        runCatching {
            advertiser?.startAdvertisingSet(AdvertisingSetParameters.Builder().setLegacyMode(true).setConnectable(false).setScannable(false)
                .setInterval(AdvertisingSetParameters.INTERVAL_LOW).setTxPowerLevel(AdvertisingSetParameters.TX_POWER_HIGH).build(),
                data(u), null, null, null, onSet)
        }.onFailure { Log.w(TAG, "no pudo anunciar: $it"); starting = false; shown = null }
    }

    /** Cada 300 ms con IRL a la vista: pasa al anuncio que sigue y publica lo escuchado. */
    fun tick(ctx: Context, say: List<Msg>) {
        missing = when {
            adapter(ctx)?.isEnabled != true -> t("Prendé Bluetooth", "Turn on Bluetooth")
            Build.VERSION.SDK_INT < 31 && ctx.getSystemService(LocationManager::class.java)?.let {
                it.isProviderEnabled(LocationManager.GPS_PROVIDER) || it.isProviderEnabled(LocationManager.NETWORK_PROVIDER)
            } != true -> t("Prendé Ubicación", "Turn on Location")
            else -> null
        }
        if (missing != null) return stop()
        val now = SystemClock.elapsedRealtime()
        if (!scanning && now >= retryAt) runCatching {
            scanner = adapter(ctx)?.bluetoothLeScanner
            scanner?.startScan(
                listOf(ScanFilter.Builder().setServiceUuid(ParcelUuid(UUID(MAGIC.toLong() shl 48, 0)), ParcelUuid(UUID(0xFFFFL shl 48, 0))).build()),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), onHeard)
            scanning = true
        }.onFailure { Log.w(TAG, "no pudo escuchar: $it"); retryAt = now + 10_000 }
        if (say.isNotEmpty()) show(ctx, say[turn++ % say.size].toUuid())
        at.filterValues { now - it > FORGET_MS }.keys.toList().forEach { at -= it; heard -= it }
        if (peers != heard) peers = heard.toMap()
    }

    /** Se bloqueó el celu, o se dejó IRL, con un switch off en curso: queda un solo anuncio fijo y no se escucha más. */
    fun hold(ctx: Context, m: Msg) {
        if (!airAllowed(ctx) || adapter(ctx)?.isEnabled != true) return stop()
        stopScan()
        show(ctx, m.toUuid())
    }

    private fun stopScan() {
        if (scanning) runCatching { scanner?.stopScan(onHeard) }
        scanning = false
        heard.clear()
        at.clear()
        peers = emptyMap()
    }

    fun stop() {
        stopScan()
        wanted = null
        starting = false
        stopAdvertising()
    }
}
