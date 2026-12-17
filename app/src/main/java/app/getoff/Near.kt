package app.getoff

import android.Manifest
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionOptions
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.ConnectionType
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import java.security.MessageDigest
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// Cierre de la juntada sin escanear: los mismos códigos Mío y Final de Ronda.kt, por conexión cercana en vez de QR.
// Solo está prendida en las pantallas de cierre. Quien no conecta usa el QR, que lleva exactamente lo mismo.

private const val SERVICE = "app.getoff.irl"
private const val TAG = "OffNear"
private const val RETRY_MS = 1_500L
private const val CONNECT_TIMEOUT_MS = 20_000L

/** Android 12 o menos pediría ubicación: ahí queda el QR. */
val NEAR_PERMISSIONS: Array<String> = if (Build.VERSION.SDK_INT < 33) NEAR_OLD_PERMISSIONS else arrayOf(
    Manifest.permission.BLUETOOTH_ADVERTISE, Manifest.permission.BLUETOOTH_CONNECT,
    Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.NEARBY_WIFI_DEVICES,
)

fun nearAllowed(ctx: Context) = NEAR_PERMISSIONS.isNotEmpty() &&
    NEAR_PERMISSIONS.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

/** Qué hay que prender para que conecte, o null si está todo. */
private fun nearMissing(ctx: Context): String? = when {
    ctx.getSystemService(BluetoothManager::class.java)?.adapter?.isEnabled != true -> t("Prendé Bluetooth.", "Turn on Bluetooth.")
    Build.VERSION.SDK_INT in 28..30 && ctx.getSystemService(LocationManager::class.java)?.isLocationEnabled != true ->
        t("Prendé Ubicación: en este Android hace falta para encontrar celus cercanos.", "Turn on Location: this Android version needs it to find nearby phones.")
    else -> null
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }

/** Con qué nombre se anuncia una juntada: deja encontrarla sin decir su código. */
fun nearTag(nonce: String) = MessageDigest.getInstance("SHA-256").digest("off:$nonce".toByteArray()).hex().take(12)

/**
 * Prueba de que conozco el código de la juntada (se pasó por QR, en persona). Va atada al token de esta
 * conexión y al rol: no sirve copiarla para otra conexión ni devolvérsela a quien la mandó.
 * ponytail: el código tiene 32 bits; alargarlo en Sala si alguna vez viaja algo más que puntos.
 */
fun nearProof(nonce: String, token: ByteArray, host: Boolean): String =
    Mac.getInstance("HmacSHA256").run {
        init(SecretKeySpec(nonce.toByteArray(), "HmacSHA256"))
        update(if (host) 1 else 0)
        doFinal(token).hex()
    }

/**
 * Cómo se anuncia el anfitrión. Con [group] también lo reconocen los del grupo, que todavía no tienen el código
 * de la juntada. Cambia en cada juntada: de afuera no se ve de qué grupo es. Al cerrar ([closing]) se anuncia distinto:
 * ahí solo entra quien avisó que había llegado, no cualquiera del grupo que abra la app.
 */
fun nearName(nonce: String, group: String, closing: Boolean): String =
    nearTag(nonce).let { tag -> tag + nearTag("$group:$tag:$closing") }

/** El grupo de una juntada que arranca, si es uno de [groups] y no entré ya ([seen]). Con [closing], el de una que se está cerrando. */
fun nearGroup(name: String, groups: Set<String>, seen: Set<String>, closing: Boolean): String? {
    val tag = name.take(12)
    return groups.firstOrNull { tag !in seen && name == tag + nearTag("$it:$tag:$closing") }
}

/** Juntadas en las que ya entré: si las cancelé o terminaron, no me vuelvo a sumar solo. */
internal val nearSeen = mutableSetOf<String>()

/** Qué hace este celu en la conexión. */
internal sealed interface NearRole {
    /** Se anuncia y junta los códigos. Suma a los del grupo que estén cerca; al cerrar, solo a los que llegaron tarde. */
    data class Host(val sala: Sala, val closing: Boolean) : NearRole
    /** Ya está en la juntada: busca al anfitrión y le manda su código. */
    data class Guest(val mine: Mine, val closing: Boolean) : NearRole
    /** Espera que alguien de sus grupos arranque una juntada, para sumarse solo. En los de [arrived] espera también el cierre. */
    data class Seek(val groups: Set<String>, val arrived: Set<String>, val me: Member) : NearRole
}

/**
 * Un extremo de la conexión, al sumarse y al cerrar.
 * [onText] recibe lo mismo que daría escanear el QR del otro. Todo corre en el hilo principal.
 */
internal class Near(private val ctx: Context, private var role: NearRole,
    /** Llegué tarde y encontré la juntada cerrándose: todavía falta mandar mi código. */
    private val onClosing: (Sala) -> Unit, private val onText: (String) -> Unit) {
    private class Peer(val token: ByteArray, val secret: String?) {
        var trusted = false
        var member: String? = null
    }

    private val host = role as? NearRole.Host
    private val client = Nearby.getConnectionsClient(ctx.applicationContext)
    private val handler = Handler(Looper.getMainLooper())
    private val peers = mutableMapOf<String, Peer>()
    private val sending = mutableMapOf<Long, String>() // envío del código final: a qué miembro va
    private val startedAt = SystemClock.elapsedRealtime()
    private var final: Final? = null
    private var stopped = false
    // Invitado: a quién le estoy pidiendo conectar y con qué secreto; uno por vez.
    private var target: Pair<String, String>? = null
    private var lastFailed: String? = null
    private var mineId = 0L
    private var sala: String? = null
    private val closingNames = mutableMapOf<String, Boolean>() // qué anuncios eran de un cierre

    /** Por qué no arrancó (Bluetooth apagado, sin Play Services…), para mostrarlo. Mientras tanto queda el QR. */
    var failed by mutableStateOf<String?>(null); private set
    var connected by mutableStateOf(false); private set
    /** Invitado: el anfitrión ya recibió mi código. */
    var sent by mutableStateOf(false); private set
    /** Miembros a los que ya les llegó el código final. */
    val delivered = mutableStateListOf<String>()

    private fun log(s: String) = Log.d(TAG, "${role::class.simpleName} +${SystemClock.elapsedRealtime() - startedAt} ms: $s")
    private fun payload(s: String) = Payload.fromBytes(s.toByteArray())

    fun start() {
        nearMissing(ctx)?.let { log("falta: $it"); failed = it; return }
        if (host == null) return discover()
        // NON_DISRUPTIVE: son pocos bytes, no hace falta que Nearby corte el Wi-Fi para ir más rápido.
        client.startAdvertising(nearName(host.sala.nonce, host.sala.ronda, host.closing), SERVICE, lifecycle, AdvertisingOptions.Builder()
            .setStrategy(Strategy.P2P_STAR).setConnectionType(ConnectionType.NON_DISRUPTIVE).build())
            .addOnSuccessListener { log("anunciando") }.addOnFailureListener(::notStarted)
    }

    private fun notStarted(e: Exception) {
        log("no arrancó: $e")
        if (!stopped) failed = nearMissing(ctx) ?: t("No se pudo conectar con los celus cercanos.", "Couldn't connect to nearby phones.")
    }

    private fun discover() {
        if (stopped || target != null) return
        client.startDiscovery(SERVICE, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_STAR).build())
            .addOnSuccessListener { log("buscando") }.addOnFailureListener(::notStarted)
    }

    fun stop() {
        if (stopped) return
        stopped = true
        if (host != null) client.stopAdvertising() else client.stopDiscovery()
        // Un momento de gracia: cortar al toque puede perder el último envío.
        val open = peers.keys + listOfNotNull(target?.first)
        handler.postDelayed({ open.forEach(client::disconnectFromEndpoint) }, RETRY_MS)
    }

    /** Anfitrión: manda el código final a los que ya están y a los miembros que se conecten después. */
    fun send(f: Final) {
        if (final != null) return
        final = f
        peers.forEach { (id, p) -> sendFinal(id, p) }
    }

    private fun sendFinal(id: String, p: Peer) {
        val f = final ?: return
        val member = p.member?.takeIf { m -> f.members.any { it.id == m } } ?: return
        val payload = payload(encode(f))
        sending[payload.id] = member
        client.sendPayload(id, payload)
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            val secret = when (val role = role) {
                is NearRole.Guest -> role.mine.nonce.takeIf { info.endpointName.startsWith(nearTag(it)) }
                is NearRole.Seek -> nearGroup(info.endpointName, role.groups, nearSeen, closing = false)
                    ?: nearGroup(info.endpointName, role.arrived, nearSeen, closing = true)
                is NearRole.Host -> null
            } ?: return
            closingNames[id] = (role as? NearRole.Seek)?.let { nearGroup(info.endpointName, it.groups, nearSeen, closing = false) == null } == true
            // El que recién falló va al final: puede ser un anuncio viejo y tapar al bueno.
            if (id == lastFailed) handler.postDelayed({ request(id, secret) }, RETRY_MS) else request(id, secret)
        }
        override fun onEndpointLost(id: String) {}
    }

    private fun request(id: String, secret: String) {
        if (stopped || target != null) return
        val now = id to secret
        target = now
        log("encontrado, conectando")
        // Buscar y conectar a la vez se pelean por la radio (STATUS_RADIO_ERROR): primero se deja de buscar.
        client.stopDiscovery()
        client.requestConnection("off", id, lifecycle, ConnectionOptions.Builder().setConnectionType(ConnectionType.NON_DISRUPTIVE).build())
            .addOnFailureListener { log("no conectó: $it"); if (target === now) again(id) }
        handler.postDelayed({
            if (target === now && !connected) { log("tardó demasiado"); client.disconnectFromEndpoint(id); again(id) }
        }, CONNECT_TIMEOUT_MS)
    }

    /** Invitado: ese intento no sirvió, a buscar de nuevo. */
    private fun again(id: String) {
        peers -= id
        if (host != null || target?.first != id) return
        target = null
        connected = false
        lastFailed = id
        handler.postDelayed(::discover, RETRY_MS)
    }

    private val lifecycle = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            if (stopped || (host == null && target?.first != id)) { client.rejectConnection(id); return }
            peers[id] = Peer(info.rawAuthenticationToken, target?.second)
            client.acceptConnection(id, payloads)
        }
        override fun onConnectionResult(id: String, r: ConnectionResolution) {
            val p = peers[id]
            if (!r.status.isSuccess || p == null) { log("rechazada: ${r.status}"); again(id); return }
            // Habla primero el invitado: el anfitrión no le contesta a quien no prueba que es de la juntada o del grupo.
            p.secret?.let { client.sendPayload(id, payload(nearProof(it, p.token, host = false))) }
        }
        override fun onDisconnected(id: String) {
            log("se cortó")
            again(id)
            if (host != null) connected = peers.values.any { it.trusted }
        }
    }

    private fun matches(text: String, secret: String, p: Peer) =
        MessageDigest.isEqual(text.toByteArray(), nearProof(secret, p.token, host = host == null).toByteArray())

    /** Lo primero que llega es la prueba; sin ella no se manda ni se lee nada. */
    private fun trust(id: String, p: Peer, text: String) {
        val secret = (if (host != null) listOf(host.sala.nonce, host.sala.ronda) else listOfNotNull(p.secret)).firstOrNull { matches(text, it, p) }
        if (secret == null) {
            log("no es de esta juntada")
            client.disconnectFromEndpoint(id)
            again(id)
            return
        }
        p.trusted = true
        connected = true
        log("conectado")
        if (host != null) {
            client.sendPayload(id, payload(nearProof(secret, p.token, host = true)))
            if (secret == host.sala.ronda) client.sendPayload(id, payload(encode(host.sala)))
        } else (role as? NearRole.Guest)?.let { sendMine(id, it.mine) }
    }

    /**
     * Llegué tarde y la encontré cerrándose: sigo por la misma conexión como invitado y mando mi código ahí. Sin esto
     * habría que cortar y volver a conectar. False si ya no hay conexión: entonces se arranca otra.
     */
    fun handoff(guest: NearRole.Guest): Boolean {
        val id = target?.first ?: return false
        if (stopped || role !is NearRole.Seek || peers[id]?.trusted != true) return false
        log("sigo como invitado")
        role = guest
        sendMine(id, guest.mine)
        return true
    }

    private fun sendMine(id: String, m: Mine) {
        val payload = payload(encode(m))
        mineId = payload.id
        client.sendPayload(id, payload)
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            val p = peers[id] ?: return
            val text = payload.asBytes()?.toString(Charsets.UTF_8) ?: return
            if (stopped) return
            if (!p.trusted) return trust(id, p, text)
            val code = decode(text)
            when (val role = role) {
                is NearRole.Seek -> {
                    if (code !is Sala || code.ronda != p.secret) return
                    log("llegó la juntada")
                    if (closingNames[id] == true) return onClosing(code)
                    sala = text
                    sendMine(id, Mine(code.nonce, role.me))
                }
                is NearRole.Guest -> { log("llegó el código final"); onText(text) }
                is NearRole.Host -> {
                    if (code !is Mine) return onText(text) // de otra versión: que lo explique la pantalla
                    if (code.nonce != role.sala.nonce) return
                    p.member = code.member.id
                    log("llegó un miembro")
                    if (final == null) onText(text) else sendFinal(id, p)
                }
            }
        }
        override fun onPayloadTransferUpdate(id: String, u: PayloadTransferUpdate) {
            if (u.status != PayloadTransferUpdate.Status.SUCCESS) return
            if (u.payloadId == mineId && !stopped) {
                log("mi código llegó")
                sent = true
                sala?.let(onText) // recién ahora me sumo: el anfitrión ya sabe que entré
            }
            val member = sending.remove(u.payloadId) ?: return
            log("código final entregado")
            if (member !in delivered) delivered += member
        }
    }
}
