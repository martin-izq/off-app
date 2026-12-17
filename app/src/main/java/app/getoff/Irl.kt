package app.getoff

import androidx.compose.runtime.DisposableEffect
import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.layout.RowScope
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.journeyapps.barcodescanner.BarcodeCallback
import com.journeyapps.barcodescanner.DecoratedBarcodeView
import com.journeyapps.barcodescanner.DefaultDecoderFactory
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId

// ---------- IRL ----------

/** En qué paso de IRL está este celu. */
internal sealed interface Step {
    data object Home : Step
    data object NewGroup : Step
    /** Quien arranca la juntada muestra su código para que se sumen. `fresh`: recién arrancada (cancelar la borra). */
    data class Start(val sala: Sala, val fresh: Boolean) : Step
    /** Terminar, paso 1 del anfitrión: escanea el código de cada uno. */
    data class Host(val j: Juntada, val group: String, val to: Long, val me: Member, val others: List<Member> = emptyList()) : Step
    /** Terminar, paso 2 del anfitrión: muestra el código final. `me` null: es uno ya saldado que se muestra de nuevo. */
    data class HostFinal(val final: Final, val me: Member?) : Step
    /** Terminar, invitado: muestra su código y después escanea el final. */
    data class Guest(val nonce: String, val host: String, val me: Member) : Step
    /** Resultado de saldar: el código final si salió bien, o el error. */
    data class Done(val final: Final?, val error: String?) : Step
}

internal fun minuteNow() = System.currentTimeMillis() / 60_000 * 60_000
internal fun newCode() = java.util.UUID.randomUUID().toString().take(8)

private fun times(n: Int) = t(if (n == 1) "1 vez" else "$n veces", if (n == 1) "once" else "$n times")
private val OLD_CODE get() = t("Ese código es de otra versión de Off. Actualicen la app y vuelvan a escanear.", "That code is from another version of Off. Update the app and scan again.")
private val NOT_OFF get() = t("Ese código no es de off.", "That code isn't from off.")
private val OTHER get() = t("Ese código es de otra juntada.", "That code is from another hangout.")
private val OWN get() = t("Ese es tu propio código.", "That's your own code.")
private fun notFinal(host: String) = t("Ese no es el código final. Esperá a que $host lo muestre.", "That's not the final code. Wait for $host to show it.")
private fun hostName(host: String) = host.ifEmpty { t("quien la arrancó", "whoever started it") }

private fun Long.date() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()
private fun Long.clock() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))

@Composable
internal fun Ronda(s: Snapshot, open: (Sheet) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    var step by remember { mutableStateOf<Step>(Step.Home) }
    // Grupo abierto. Null: la lista de grupos.
    var selected by remember { mutableStateOf<String?>(null) }
    val group = s.groups.firstOrNull { it.id == selected }
    // Por qué falló el último escaneo. Se borra al cambiar de paso.
    var notice by remember { mutableStateOf<String?>(null) }
    // Llegué tarde y la encontré cerrándose: esa conexión sigue para mandar mi código, no se abre otra.
    var handed by remember { mutableStateOf<Near?>(null) }
    fun go(next: Step) { step = next; notice = null; if (next !is Step.Guest) handed = null }
    val haptic = LocalHapticFeedback.current
    fun member(gid: String, from: Long, to: Long, since: Long = from, then: (Member) -> Unit) = scope.launch {
        then(withContext(Dispatchers.Default) { myMember(ctx, store, gid, from, to, since) })
    }
    fun finish(f: Final, me: Member) {
        selected = f.ronda
        val error = applyFinal(store, f, me)
        go(Step.Done(f.takeIf { error == null }, error))
        onChanged()
    }
    // Conexión cercana para el cierre: se pide al entrar a la juntada, con todos presentes. Sin permiso queda el QR.
    var near by remember { mutableStateOf(nearAllowed(ctx)) }
    val nearAsk = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { near = nearAllowed(ctx) }
    fun askNear() { if (!near && NEAR_PERMISSIONS.isNotEmpty()) nearAsk.launch(NEAR_PERMISSIONS) }
    // Recién sumado: avisarle al anfitrión que entré. De paso se ve si la conexión anda, con todos todavía ahí.
    var hello by remember { mutableStateOf<Mine?>(null) }
    var greeted by remember { mutableStateOf<String?>(null) } // juntada cuyo anfitrión ya me tiene en la lista
    var joinedTo by remember { mutableStateOf<String?>(null) }
    // Anfitrión: quiénes avisaron que entraron a esta juntada.
    var joined by remember { mutableStateOf<List<Member>>(emptyList()) }
    val me = s.nickname.orEmpty()
    fun start(g: GroupView) {
        val sala = Sala(newCode(), g.id, minuteNow(), me, g.name)
        store.group(g.id).apply {
            juntada = Juntada(sala.from, sala.nonce, me, mine = true)
            // Una juntada nueva: la que quedó sin terminar ya no se va a saldar.
            pending = null
            arrived = null
        }
        joined = emptyList()
        go(Step.Start(sala, fresh = true))
        askNear()
        onChanged()
    }
    /** El código de quien arrancó una juntada: me sumo, y si el grupo es nuevo para este celu, entro a él. */
    fun join(sala: Sala, near: Boolean) {
        joinGroup(store, Group(sala.ronda, sala.group.ifEmpty { t("Grupo de ${sala.host.ifEmpty { "amigos" }}", "${sala.host.ifEmpty { "Friends" }}'s group") }))
        store.group(sala.ronda).apply {
            if (juntada?.nonce != sala.nonce) pending = null
            val since = juntada?.takeIf { it.nonce == sala.nonce }?.since ?: sinceFor(sala.from, arrived ?: minuteNow())
            juntada = Juntada(sala.from, sala.nonce, sala.host, mine = false, since)
            arrived = null
        }
        selected = sala.ronda
        go(Step.Home)
        nearSeen += nearTag(sala.nonce)
        hello = if (near) null else Mine(sala.nonce, Member(s.myId, me, 0, 0))
        if (near) greeted = sala.nonce
        joinedTo = sala.nonce
        askNear()
        onChanged()
    }
    /** Terminar: quien la arrancó escanea a cada uno; los demás muestran su código. */
    fun end(gid: String, pending: Pending?, j: Juntada) {
        val now = minuteNow()
        askNear()
        hello = null
        if (j.mine) {
            member(gid, j.from, now) { go(Step.Host(j, gid, now, normalized(j.nonce, it))) }
            return
        }
        // Si ya mostré mi código, muestro el mismo: es el que tiene el anfitrión.
        pending?.takeIf { it.mine.nonce == j.nonce }?.let { return go(Step.Guest(j.nonce, it.host, it.mine.member)) }
        member(gid, j.from, now, j.since) {
            val mine = normalized(j.nonce, it)
            // Queda guardado por si se cierra la app antes del código final.
            store.group(gid).pending = Pending(Mine(j.nonce, mine), hostName(j.host), System.currentTimeMillis())
            go(Step.Guest(j.nonce, hostName(j.host), mine))
            onChanged()
        }
    }
    fun onScanned(raw: String, near: Boolean = false) {
        val code = decode(raw)
        if (code == null && otherVersion(raw)) {
            notice = OLD_CODE
            return
        }
        notice = when (val st = step) {
            is Step.Start -> {
                if (code is Mine && code.nonce == st.sala.nonce) {
                    if (joined.none { it.id == code.member.id }) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    joined = joined.filter { it.id != code.member.id } + code.member
                }
                null
            }
            is Step.Host -> when {
                code == null -> NOT_OFF
                code is Mine && code.nonce != st.j.nonce -> OTHER
                code is Mine && code.member.id == st.me.id -> OWN
                code is Mine -> {
                    if (st.others.none { it.id == code.member.id }) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    step = st.copy(others = st.others.filter { it.id != code.member.id } + code.member); null
                }
                else -> t("Ese no es el código de una persona: pedile que toque «Terminar y repartir» y te muestre el suyo.",
                    "That isn't a person's code: ask them to tap “Finish and settle” and show you theirs.")
            }
            is Step.Guest -> when {
                code is Final && code.nonce == st.nonce -> { finish(code, st.me); null }
                code == null -> NOT_OFF
                code is Final -> OTHER
                else -> notFinal(st.host)
            }
            else -> when (code) {
                null -> NOT_OFF
                is Sala -> { join(code, near); null }
                is Final -> s.groups.firstNotNullOfOrNull { g -> g.pending?.takeIf { it.mine.nonce == code.nonce } }
                    ?.let { finish(code, it.mine.member); null } ?: OTHER
                is Mine -> t("Ese es el código de alguien para terminar la juntada: lo escanea quien la arrancó.",
                    "That's someone's code for finishing the hangout: whoever started it scans it.")
            }
        }
    }
    var visible by remember { mutableStateOf(true) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_START) visible = true
            if (e == Lifecycle.Event.ON_STOP) visible = false
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // Los del grupo se suman solos a la próxima juntada: con IRL abierto, este celu espera que alguien la arranque.
    val idle = s.groups.filter { it.juntada == null }
    /** Para cerrar: mismo anuncio en los dos pasos, así no se corta la conexión entre uno y otro. */
    fun closing(nonce: String, gid: String, from: Long) =
        NearRole.Host(Sala(nonce, gid, from, me, s.groups.firstOrNull { it.id == gid }?.name.orEmpty()), closing = true)
    // Prendida solo para sumarse y para cerrar. Lo que llega entra por el mismo lugar que un QR escaneado.
    val role: NearRole? = when (val st = step) {
        is Step.Host -> closing(st.j.nonce, st.group, st.j.from)
        is Step.HostFinal -> st.me?.let { closing(st.final.nonce, st.final.ronda, st.final.from) }
        is Step.Guest -> NearRole.Guest(Mine(st.nonce, st.me), closing = true)
        is Step.Start -> NearRole.Host(st.sala, closing = false)
        Step.Home -> hello?.let { NearRole.Guest(it, closing = false) }
            ?: if (visible && idle.isNotEmpty()) NearRole.Seek(idle.map { it.id }.toSet(), idle.filter { it.arrived != null }.map { it.id }.toSet(), Member(s.myId, me, 0, 0)) else null
        else -> null
    }
    var attempt by remember { mutableIntStateOf(0) }
    var link: Near? = null
    val onClosing by rememberUpdatedState { sala: Sala ->
        join(sala, near = true)
        handed = link
        store.group(sala.ronda).juntada?.let { end(sala.ronda, null, it) }
        Unit
    }
    val onCode by rememberUpdatedState { raw: String -> onScanned(raw, near = true) }
    link = remember(role, near, attempt, handed) {
        val h = handed
        when {
            h != null && (role !is NearRole.Guest || h.handoff(role)) -> h // mientras se arma mi código, la conexión espera
            near && role != null -> Near(ctx, role, { onClosing(it) }) { onCode(it) }
            else -> null
        }
    }
    DisposableEffect(link) {
        link?.start()
        onDispose { link?.stop() }
    }
    LaunchedEffect(link, link?.sent) {
        val mine = hello ?: return@LaunchedEffect
        if (link == null) return@LaunchedEffect
        if (link.sent) greeted = mine.nonce else delay(60_000) // si en un minuto no encontró al anfitrión, no seguir buscando
        hello = null
    }
    var forceQr by remember(role) { mutableStateOf(false) }
    val qr = link == null || link.failed != null || forceQr
    val zxing = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(::onScanned) }
    // El lector de Google (sin permiso de cámara). Sin Play Services o sin el módulo descargado falla y se usa zxing.
    fun launchScan() {
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
        GmsBarcodeScanning.getClient(ctx, options).startScan()
            .addOnSuccessListener { b -> b.rawValue?.let(::onScanned) }
            .addOnFailureListener {
                zxing.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("").setBeepEnabled(false).setOrientationLocked(false))
            }
    }
    var cancelJuntada by remember { mutableStateOf(false) }
    var leave by remember { mutableStateOf(false) }
    fun create(nick: String, name: String) {
        if (s.nickname == null) store.nickname = cleanName(nick)
        val g = Group(newCode(), cleanName(name))
        joinGroup(store, g)
        selected = g.id
        go(Step.Home)
        onChanged()
    }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        link?.failed?.takeIf { role !is NearRole.Seek }?.let { why ->
            Notice(why) { TextLink(t("Reintentar", "Try again")) { attempt++ } }
        }
        when (val st = step) {
            Step.Home -> when {
                group == null && s.groups.isEmpty() -> IrlEmpty(s, open, notice, onJoin = ::launchScan, onCreate = ::create)
                group == null -> IrlGroups(s, open, notice, onOpen = { selected = it }, onNew = { go(Step.NewGroup) }, onJoin = ::launchScan)
                group.juntada != null -> Juntada(group, group.juntada, notice, near,
                    inside = when {
                        joinedTo != group.juntada.nonce -> null
                        greeted == group.juntada.nonce -> t("Ya estás adentro y ${hostName(group.juntada.host)} te ve en la lista. Dejá el celu.", "You're in, and ${hostName(group.juntada.host)} can see you on the list. Put your phone down.")
                        else -> t("Ya estás adentro. Dejá el celu.", "You're in. Put your phone down.")
                    },
                    onBack = { selected = null }, onCancel = { cancelJuntada = true }, onFinish = { end(group.id, group.pending, group.juntada) },
                    onShowCode = { go(Step.Start(Sala(group.juntada.nonce, group.id, group.juntada.from, me, group.name), fresh = false)) },
                    onScanFinal = ::launchScan)
                group.arrived != null -> Arrived(group, group.arrived, notice, near, onBack = { selected = null }, onScan = ::launchScan) {
                    store.group(group.id).arrived = null
                    onChanged()
                }
                else -> RondaHome(s, group, open, notice,
                    onArrived = { store.group(group.id).arrived = minuteNow(); askNear(); onChanged() },
                    onBack = { selected = null },
                    onStart = { start(group) },
                    onJoin = ::launchScan,
                    onShowLast = { f -> go(Step.HostFinal(f, null)) },
                    onScanPending = { p -> go(Step.Guest(p.mine.nonce, p.host, p.mine.member)); launchScan() },
                    onInvite = { shareInvite(ctx, Invite(Group(group.id, group.name), me)) },
                    onLeave = { leave = true })
            }
            Step.NewGroup -> NewGroup(onBack = { go(Step.Home) }) { create(me, it) }
            is Step.Start -> QrStep(
                null, if (st.fresh) t("Que se sumen", "Have them join") else t("Para sumarse", "To join"),
                if (!qr) t("Los de «${st.sala.group}» abren IRL y se suman solos. Quien es nuevo escanea este código.",
                    "People in “${st.sala.group}” open IRL and join on their own. Anyone new scans this code.")
                else t("Los demás tocan «Me sumo a una juntada» y escanean este código. Para todos arranca a las ${st.sala.from.clock()}.",
                    "Everyone else taps “Join a hangout” and scans this code. It starts at ${st.sala.from.clock()} for everyone."),
                encode(st.sala), notice,
                back = if (st.fresh) t("Cancelar", "Cancel") else t("‹ Volver", "‹ Back"),
                onCancel = {
                    // Recién arrancada y sin que nadie se sume todavía: cancelar no deja nada en curso.
                    if (st.fresh) store.group(st.sala.ronda).juntada = null
                    go(Step.Home)
                    onChanged()
                },
            ) {
                if (link != null && link.failed == null) Text(
                    if (joined.isEmpty()) t("Acá aparecen los que se van sumando.", "People show up here as they join.")
                    else t("Adentro: ", "In: ") + joined.joinToString(", ") { it.name },
                    color = if (joined.isEmpty()) Muted else Sand, fontSize = 15.sp, textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
                PrimaryButton(if (st.fresh) t("Ya se sumaron todos", "Everyone's in") else t("Listo", "Done")) { go(Step.Home) }
            }
            is Step.Host -> QrStep(
                if (qr) t("Terminar · paso 1 de 2", "Finish · step 1 of 2") else null,
                if (qr) t("Escaneá el código de cada uno", "Scan everyone's code") else t("Cerrando la juntada", "Closing the hangout"),
                if (!qr) t("Que cada uno abra off. y toque «Terminar y repartir». Se suman solos.", "Have everyone open off. and tap “Finish and settle”. They show up on their own.")
                else t("Cada uno toca «Terminar y repartir» y pone su código frente a la cámara, uno atrás del otro.",
                    "Everyone taps “Finish and settle” and holds their code up to the camera, one after another."),
                null, notice, back = t("‹ Volver", "‹ Back"), onCancel = { go(Step.Home) },
            ) {
                val camera = !qr || ContinuousScanner(::onScanned)
                Text(if (!qr) (if (st.others.isEmpty()) t("Buscando celus cercanos…", "Looking for nearby phones…") else t("Listos", "Ready"))
                    else if (st.others.isEmpty()) t("Todavía no escaneaste a nadie", "You haven't scanned anyone yet") else t("Ya escaneaste", "Scanned"),
                    color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
                Row(Modifier.padding(top = 8.dp, bottom = 16.dp).heightIn(min = 34.dp).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    st.others.forEach {
                        Text(it.name, color = Sand, fontSize = 14.sp, modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(Card)
                            .padding(horizontal = 14.dp, vertical = 8.dp))
                    }
                }
                // Sin permiso de cámara: el lector de Google, de a uno.
                if (!camera) PrimaryButton(if (st.others.isEmpty()) t("Escanear un código", "Scan a code") else t("Escanear a otro", "Scan another")) { launchScan() }
                if (!qr) TextAction(t("¿Alguien no aparece? Usar QR", "Someone missing? Use QR")) { forceQr = true }
                if (st.others.isEmpty()) { if (qr) Text(t("Escaneá al menos a una persona para repartir.", "Scan at least one person to settle up."), color = Faint, fontSize = 15.sp,
                    textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp)) }
                else PrimaryButton(t("Cerrar con ${st.others.size + 1}", "Close with ${st.others.size + 1}")) {
                    go(Step.HostFinal(Final(st.j.nonce, st.group, st.j.from, st.to, listOf(st.me) + st.others), st.me))
                }
            }
            is Step.HostFinal -> {
                // Les llega solo; si a alguien no le llegó enseguida, aparece el QR para escanear.
                var waited by remember { mutableStateOf(false) }
                LaunchedEffect(link) {
                    link?.send(st.final)
                    delay(5_000)
                    waited = true
                }
                val all = st.me != null && link != null && st.final.members.all { it.id == st.me.id || it.id in link.delivered }
                LaunchedEffect(all) { if (all) finish(st.final, st.me!!) }
                val missing = st.final.members.filter { it.id != st.me?.id && it.id !in link?.delivered.orEmpty() }
                if (st.me != null && !qr && !waited) QrStep(null, t("Mandando el resultado…", "Sending the result…"),
                    missing.joinToString(", ") { it.name }, null, null, back = t("‹ Volver", "‹ Back"), onCancel = { go(Step.Home) }) {}
                else QrStep(
                if (st.me != null) t("Terminar · paso 2 de 2", "Finish · step 2 of 2") else null,
                if (st.me != null && link?.delivered?.isNotEmpty() == true) t("Falta que escaneen: ${missing.joinToString(", ") { it.name }}", "Still need to scan: ${missing.joinToString(", ") { it.name }}")
                else t("Que todos escaneen el código final", "Have everyone scan the final code"),
                if (st.me != null) t("Lo escanean con «Escanear el código final». Cada celu calcula el reparto y llega al mismo resultado.",
                    "They scan it with “Scan the final code”. Every phone works out the split and gets the same result.")
                else t("Es el de la última juntada. Quien se fue antes lo escanea y le queda saldado igual.", "It's from the last hangout. Whoever left early scans it and is settled too."),
                encode(st.final), null, back = t("‹ Volver", "‹ Back"), onCancel = { go(Step.Home) }) {
                if (st.me != null) PrimaryButton(t("Todos lo escanearon", "Everyone scanned it")) { finish(st.final, st.me) }
                else PrimaryButton(t("Listo", "Done")) { go(Step.Home) }
                }
            }
            is Step.Guest -> if (!qr) QrStep(
                null, t("Cerrando la juntada", "Closing the hangout"),
                if (link?.connected == true) t("Conectado con ${st.host}. El resultado llega solo.", "Connected to ${st.host}. The result will show up on its own.")
                else t("Buscando a ${st.host}…", "Looking for ${st.host}…"),
                null, notice, back = t("‹ Volver", "‹ Back"), onCancel = { go(Step.Home) }) {
                TextAction(t("¿No conecta? Usar QR", "Not connecting? Use QR")) { forceQr = true }
            }
            else QrStep(
                t("Terminar · paso 1 de 2", "Finish · step 1 of 2"), t("Mostrale tu código a ${st.host}", "Show your code to ${st.host}"),
                t("Cuando haya escaneado a todos, ${st.host} muestra el código final.", "Once they've scanned everyone, ${st.host} shows the final code."),
                encode(Mine(st.nonce, st.me)), notice, back = t("‹ Volver", "‹ Back"), onCancel = { go(Step.Home) }) {
                PrimaryButton(t("Paso 2: escanear el código final", "Step 2: scan the final code")) { launchScan() }
            }
            is Step.Done -> RondaDone(st, s.myId, group?.name ?: "IRL", open, onOk = { go(Step.Home) }, onRetry = { go(Step.Home) })
        }
        if (role is NearRole.Seek && link != null && (link.failed != null || group?.arrived == null)) {
            val why = link.failed
            Text(if (why == null) t("Si alguien del grupo arranca una juntada cerca, te sumás solo.", "If someone in the group starts a hangout nearby, you join on your own.")
                else t("Para sumarte solo: $why", "To join on your own: $why"),
                color = Faint, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
            if (why != null) TextAction(t("Reintentar", "Try again")) { attempt++ }
            Spacer(Modifier.height(20.dp))
        }
    }
    if (cancelJuntada) IrlConfirm(t("¿Cancelar la juntada?", "Cancel the hangout?"),
        if (group?.juntada?.mine == true) t("La terminás vos: si la cancelás, nadie la puede repartir.", "You're the one who finishes it: if you cancel, nobody can settle it.")
        else t("Se cancela en tu celu. Si los demás la terminan, no entrás en el reparto.", "It's cancelled on your phone. If the others finish it, you're not in the split."),
        t("Cancelar juntada", "Cancel hangout"), t("Seguir", "Keep going"),
        onYes = { group?.let { store.group(it.id).apply { juntada = null; pending = null } }; cancelJuntada = false; onChanged() }, onNo = { cancelJuntada = false })
    if (leave) IrlConfirm(t("¿Salir de «${group?.name ?: "este grupo"}»?", "Leave “${group?.name ?: "this group"}”?"),
        t("Se borran el pozo y las juntadas del grupo en este celu. Tus puntos y tu nombre quedan.",
            "The group's pot and hangouts are deleted from this phone. Your points and name stay."),
        t("Salir", "Leave"), t("Cancelar", "Cancel"),
        onYes = { group?.let { store.leaveGroup(it.id) }; selected = null; leave = false; onChanged() }, onNo = { leave = false })
}

// ---------- Piezas ----------

/** Título fuerte arriba a la izquierda, con algo chico a la derecha. */
@Composable
private fun TopBar(title: String, right: @Composable () -> Unit = {}) =
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        right()
    }

@Composable
private fun Back(text: String, onClick: () -> Unit) = Text(text, color = Muted, fontSize = 15.sp,
    modifier = Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp))

/** Aviso o error: caja suave con texto en el color de error. */
@Composable
private fun Notice(text: String, top: Dp = 16.dp, content: @Composable ColumnScope.() -> Unit = {}) = Column(
    Modifier.padding(top = top).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ErrBg).padding(horizontal = 14.dp, vertical = 12.dp),
) {
    Text(text, color = ErrFg, fontSize = 14.sp, lineHeight = 20.sp)
    content()
}

@Composable
private fun InfoBox(text: String) = Text(text, color = Body, fontSize = 14.sp, lineHeight = 20.sp,
    modifier = Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Card).padding(horizontal = 14.dp, vertical = 12.dp))

/** Número grande con su unidad al lado. */
@Composable
private fun BigNumber(n: String, unit: String, color: Color = Sand, size: Int = 96) =
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(n, color = color, fontSize = size.sp, lineHeight = size.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-size / 20).sp)
        Text(unit, color = Muted, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = (size / 7).dp))
    }

/** Fila de dos líneas con valor a la derecha. */
@Composable
private fun Row2(
    title: String, sub: String, subColor: Color, value: String, valueColor: Color = Sand,
    bold: Boolean = false, live: Boolean = false, onClick: (() -> Unit)? = null,
) = Column {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Sand, fontSize = 15.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
            if (sub.isNotEmpty()) Text(sub, color = subColor, fontSize = 13.sp, modifier = Modifier.padding(top = 2.dp))
        }
        // En curso: el punto naranja y la palabra, como en la sesión y el modo mesa.
        if (live) Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
            Text(t("En curso", "In progress"), color = Sand, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
        }
        else if (value.isNotEmpty()) Text(value, color = valueColor, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (onClick != null) Text("›", color = Faint, fontSize = 16.sp)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
}

@Composable
private fun IrlConfirm(title: String, body: String, yes: String, no: String, onYes: () -> Unit, onNo: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    containerColor = SheetBg,
    title = { Text(title, color = Sand, fontWeight = FontWeight.SemiBold) },
    text = { Text(body, color = Body) },
    confirmButton = { TextButton(onYes) { Text(yes, color = Sand, fontWeight = FontWeight.SemiBold) } },
    dismissButton = { TextButton(onNo) { Text(no, color = Muted) } },
)

/** Lo que me toca en una juntada. */
private fun Final.mine(me: String) = outcome(this).firstOrNull { it.id == me }

// ---------- Pantallas ----------

/** Sin grupos: crear el primero o entrar al de otro. */
@Composable
private fun IrlEmpty(s: Snapshot, open: (Sheet) -> Unit, notice: String?, onJoin: () -> Unit, onCreate: (nick: String, name: String) -> Unit) {
    var nick by remember { mutableStateOf(s.nickname.orEmpty()) }
    var name by remember { mutableStateOf("") }
    TopBar("IRL") { TextLink(t("Cómo funciona", "How it works")) { open(Sheet.RondaRules) } }
    Row(Modifier.padding(top = 24.dp)) {
        Text(t("Juntá\na tu gente", "Get your\npeople together"), color = Sand, fontSize = 44.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1.5).sp)
        Text(".", color = Accent, fontSize = 44.sp, lineHeight = 46.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.align(Alignment.Bottom))
    }
    Text(t("Si alguien se pasa de redes, esos puntos van al pozo del grupo. Se reparte solo cuando se juntan en persona.",
        "Go over on social media and those points go into the group pot. It's only split when you meet in person."),
        color = Body, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 12.dp, bottom = 28.dp))
    // Con nombre ya elegido no se pregunta de nuevo: se cambia en Ajustes.
    if (s.nickname == null) {
        NameField(nick) { nick = it }
        Spacer(Modifier.height(12.dp))
    }
    NameField(name, t("Nombre del grupo", "Group name")) { name = it }
    Spacer(Modifier.height(32.dp))
    PrimaryButton(t("Crear grupo", "Create group"), enabled = cleanName(name).isNotEmpty() && cleanName(nick).isNotEmpty()) { onCreate(nick, name) }
    TextAction(t("Me sumo a una juntada", "Join a hangout"), onJoin)
    notice?.let { Notice(it, top = 4.dp) }
    Spacer(Modifier.height(12.dp))
}

/** La pestaña IRL sin grupo abierto: tus grupos, crear uno o sumarte a una juntada. */
@Composable
private fun IrlGroups(s: Snapshot, open: (Sheet) -> Unit, notice: String?, onOpen: (String) -> Unit, onNew: () -> Unit, onJoin: () -> Unit) {
    TopBar("IRL") { TextLink(t("Cómo funciona", "How it works")) { open(Sheet.RondaRules) } }
    Spacer(Modifier.height(24.dp))
    BigNumber("${s.rondaLedger.sumOf { it.amount }}", t("ganados en juntadas", "won at hangouts"))
    Spacer(Modifier.height(20.dp))
    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
    s.groups.forEach { g ->
        val last = g.meetings.firstOrNull()
        val (sub, subColor) = when {
            g.pending != null -> t("falta escanear el código final", "final code not scanned yet") to ErrFg
            last != null -> t("${last.members.size} personas · última juntada ${ago(last.to)}", "${last.members.size} people · last hangout ${ago(last.to)}") to Muted
            else -> t("todavía sin juntadas", "no hangouts yet") to Muted
        }
        val debt = g.sinceSettle.second
        val delta = last?.mine(s.myId)?.delta
        Row2(g.name, sub, subColor,
            if (debt > 0) t("ponés $debt", "you put in $debt") else delta?.let(::signed).orEmpty(),
            if (debt <= 0 && (delta ?: 0) > 0) Accent else Sand, bold = true, live = g.juntada != null) { onOpen(g.id) }
    }
    Spacer(Modifier.height(32.dp))
    PrimaryButton(t("Nuevo grupo", "New group"), onClick = onNew)
    // Para entrar al grupo de otro: escanear el código de quien arranca la juntada.
    TextAction(t("Me sumo a una juntada", "Join a hangout"), onJoin)
    notice?.let { Notice(it, top = 4.dp) }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun NewGroup(onBack: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    val ok = cleanName(name).isNotEmpty()
    Back("‹ IRL", onBack)
    Text(t("Nuevo grupo", "New group"), color = Sand, fontSize = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp,
        modifier = Modifier.padding(top = 24.dp, bottom = 28.dp))
    NameField(name, t("Nombre del grupo", "Group name")) { name = it }
    Text("${name.length}/20", color = Faint, fontSize = 13.sp, textAlign = TextAlign.End, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    Text(t("Invitalos con un link o que escaneen tu código en la primera juntada. Nadie necesita cuenta.",
        "Invite them with a link, or they scan your code at the first hangout. Nobody needs an account."),
        color = Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 12.dp))
    Spacer(Modifier.height(40.dp))
    PrimaryButton(t("Crear grupo", "Create group"), enabled = ok) { onCreate(name) }
    Text(if (ok) "" else t("Ponele un nombre al grupo.", "Give the group a name."), color = Faint, fontSize = 13.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 18.dp))
}

@Composable
private fun RondaHome(
    s: Snapshot, g: GroupView, open: (Sheet) -> Unit, notice: String?,
    onArrived: () -> Unit, onBack: () -> Unit, onStart: () -> Unit, onJoin: () -> Unit, onShowLast: (Final) -> Unit,
    onScanPending: (Pending) -> Unit, onInvite: () -> Unit, onLeave: () -> Unit,
) {
    val (earned, debt) = g.sinceSettle
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Back("‹ IRL", onBack) }
        TextLink(t("Invitar", "Invite"), onInvite)
        TextLink(t("Cómo funciona", "How it works")) { open(Sheet.RondaRules) }
    }
    Text(g.name, color = Sand, fontSize = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp, modifier = Modifier.padding(top = 8.dp))
    g.pending?.let { p ->
        Notice(t("Te quedó sin terminar la juntada del ${p.at.date().label("EEEE").lowercase()}: falta que escanees el código final. " +
            "Pedíselo a ${p.host}: lo puede mostrar de nuevo desde el grupo.",
            "Your ${p.at.date().label("EEEE")} hangout isn't finished: you still need to scan the final code. " +
            "Ask ${p.host}: they can show it again from the group.")) {
            Text(t("Escanear el código final", "Scan the final code"), color = Bg, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 10.dp).heightIn(min = 40.dp).clip(CircleShape).background(Sand)
                    .clickable(role = Role.Button) { onScanPending(p) }.padding(horizontal = 16.dp, vertical = 11.dp))
        }
    }
    notice?.let { Notice(it) }
    Text(t("Desde la última juntada", "Since the last hangout"), color = Muted, fontSize = 17.sp, modifier = Modifier.padding(top = 20.dp))
    BigNumber("$earned", t("ganados", "earned"))
    Text(if (debt > 0) t("Ponés $debt en el pozo", "You put $debt into the pot") else t("No ponés nada en el pozo", "You put nothing into the pot"), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    // La última juntada: lo único del grupo que este celu sabe de los demás.
    g.meetings.firstOrNull()?.let { last ->
        Spacer(Modifier.height(24.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        outcome(last).sortedByDescending { it.delta }.forEachIndexed { i, o ->
            val mine = o.id == s.myId
            Column {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("${i + 1}", color = Faint, fontSize = 13.sp, modifier = Modifier.width(20.dp))
                    Text(if (mine) t("Vos", "You") else o.name, color = Sand, fontSize = 15.sp,
                        fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.weight(1f))
                    Text(why(o), color = Muted, fontSize = 13.sp)
                    Text(signed(o.delta), color = if (o.delta > 0) Accent else Muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.End, modifier = Modifier.width(48.dp))
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
            }
        }
    }
    if (g.meetings.isNotEmpty()) {
        Text(t("Juntadas", "Hangouts"), color = Faint, fontSize = 13.sp, modifier = Modifier.padding(top = 20.dp, bottom = 4.dp))
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
        g.meetings.take(5).forEach { f ->
            val mine = f.mine(s.myId)
            val detail = t("${f.members.size} personas", "${f.members.size} people") + when {
                (mine?.fine ?: 0) > 0 -> t(" · desbloqueaste ${times(mine!!.fine / UNLOCK_FINE)}", " · you unlocked ${times(mine!!.fine / UNLOCK_FINE)}")
                f.from > 0 -> t(" · juntada de ${duration(((f.to - f.from) / 60_000).toInt())}", " · ${duration(((f.to - f.from) / 60_000).toInt())} hangout")
                else -> ""
            }
            Row2(f.to.date().label("EEEE d"), detail, Muted, mine?.let { signed(it.delta) }.orEmpty(),
                if ((mine?.delta ?: 0) > 0) Accent else Sand) { open(Sheet.Meeting(f)) }
        }
        TextLink(t("Mostrar el código final de la última ›", "Show the last final code ›")) { onShowLast(g.meetings.first()) }
    }
    Spacer(Modifier.height(32.dp))
    PrimaryButton(t("Empezar juntada", "Start hangout"), onClick = onStart)
    Text(t("Vos la arrancás y la terminás. Los demás se suman escaneando tu código.", "You start it and you finish it. Everyone else joins by scanning your code."),
        color = Muted, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 8.dp))
    TextAction(t("Me sumo a una juntada", "Join a hangout"), onJoin)
    TextAction(t("Llegué, ya habían arrancado", "I'm here, they'd already started"), onArrived)
    TextAction(t("Salir del grupo", "Leave group"), onLeave)
    Spacer(Modifier.height(12.dp))
}

/** Llegué tarde: queda anotada la hora y nadie tiene que abrir su celu. Los demás me ven recién al cierre. */
@Composable
private fun Arrived(g: GroupView, at: Long, notice: String?, near: Boolean, onBack: () -> Unit, onScan: () -> Unit, onCancel: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Back("‹ ${g.name}", onBack) }
        TextLink(t("Cancelar", "Cancel"), onCancel)
    }
    Text(t("Llegaste a las", "You got here at"), color = Muted, fontSize = 17.sp, modifier = Modifier.padding(top = 24.dp))
    Text(at.clock(), color = Sand, fontSize = 96.sp, lineHeight = 96.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-4).sp)
    Text(t("Contás desde ahora. Dejá el celu.", "You count from now. Put your phone down."), color = Sand, fontSize = 17.sp, modifier = Modifier.padding(top = 12.dp))
    Text(if (near) t("Cuando terminen, abrí IRL: te sumás solo al reparto.", "When they finish, open IRL: you're added to the split on your own.")
        else t("Cuando terminen, escaneá el código de quien la arrancó.", "When they finish, scan the code of whoever started it."),
        color = Muted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 8.dp))
    notice?.let { Notice(it) }
    Spacer(Modifier.height(28.dp))
    TextAction(if (near) t("¿No conecta? Usar QR", "Not connecting? Use QR") else t("Escanear el código", "Scan the code"), onScan)
}

/** Juntada en curso, en modo mesa: el tiempo juntos, la meta del grupo y cómo se cierra. */
@Composable
private fun Juntada(
    g: GroupView, j: Juntada, notice: String?, near: Boolean, inside: String?, onBack: () -> Unit, onCancel: () -> Unit, onFinish: () -> Unit,
    onShowCode: () -> Unit, onScanFinal: () -> Unit,
) = Night {
    val ctx = LocalContext.current
    val from = j.from
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var locks by remember { mutableStateOf<List<LongRange>>(emptyList()) }
    LaunchedEffect(from) {
        while (true) {
            now = System.currentTimeMillis()
            locks = withContext(Dispatchers.Default) { lockedBetween(ctx, j.since, now) }
            delay(30_000)
        }
    }
    val min = ((now - from) / 60_000).toInt().coerceAtLeast(0)
    // Con este celu solo se sabe lo propio: la meta avanza con lo que estuve bloqueado. Al cerrar se cruza con los demás.
    val lockedMin = (locks.sumOf { it.last - it.first } / 60_000).toInt()
    val goalMin = (GROUP_GOAL_MS / 60_000).toInt()
    // Va dentro de la pantalla de IRL, que se desplaza: con un alto mínimo, lo de cerrar queda abajo de todo.
    val tall = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp - 140).dp
    Column(Modifier.fillMaxWidth().heightIn(min = tall), verticalArrangement = Arrangement.SpaceBetween) {
      Column {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).heightIn(min = 44.dp).clickable(role = Role.Button, onClickLabel = t("Volver al grupo", "Back to the group"), onClick = onBack),
                verticalAlignment = Alignment.CenterVertically) {
                LineIcon(LineIcons.BACK, Muted, "", 18.dp)
                Text(g.name, color = Muted, fontSize = 14.sp, modifier = Modifier.padding(start = 4.dp))
            }
            Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
            Text(t("En curso", "In progress"), color = Sand, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
        }
        Text(t("Juntos sin celu", "Together, phones down"), color = Muted, fontSize = 17.sp, modifier = Modifier.padding(top = 32.dp))
        Text("${min / 60}:${"%02d".format(min % 60)}", color = Sand, fontSize = 128.sp, lineHeight = 132.sp, fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-6).sp, maxLines = 1)
        Text(if (j.mine) t("La arrancaste vos a las ${from.clock()}", "You started it at ${from.clock()}")
            else t("La arrancó ${hostName(j.host)} a las ${from.clock()}", "${hostName(j.host)} started it at ${from.clock()}"),
            color = Muted, fontSize = 14.sp)
        if (j.since > from) Text(t("Llegaste a las ${j.since.clock()}: contás desde ahí.", "You got here at ${j.since.clock()}: you count from then."), color = Muted, fontSize = 14.sp)
        Row(Modifier.padding(top = 32.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("Meta del grupo: 2 h", "Group goal: 2 h"), color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (lockedMin >= goalMin) t("llegaste", "you're there") else t("faltan ${duration(goalMin - lockedMin)}", "${duration(goalMin - lockedMin)} to go"), color = Muted, fontSize = 15.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(goalMin / 30) { i ->
                Box(Modifier.weight(1f).height(12.dp).clip(CircleShape).background(Track)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth((lockedMin / 30f - i).coerceIn(0f, 1f)).background(Accent))
                }
            }
        }
        Text(t("Avanza con tu celu bloqueado. Al cerrar se ve si aguantaron todos.", "It moves while your phone is locked. When you close, you'll see if everyone held out."),
            color = Muted, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 10.dp))
        // Si estoy mirando esto, desbloqueé: cada vez que lo agarré después de haberlo dejado paga.
        if (locks.isNotEmpty()) Text(if (locks.size == 1) t("Lo agarraste 1 vez. Cada vez pone $UNLOCK_FINE en el pozo.", "You picked it up once. Each time puts $UNLOCK_FINE into the pot.")
            else t("Lo agarraste ${locks.size} veces. Cada vez pone $UNLOCK_FINE en el pozo.", "You picked it up ${locks.size} times. Each time puts $UNLOCK_FINE into the pot."),
            color = Accent, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 20.dp))
        inside?.let { Text(it, color = Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 16.dp)) }
        notice?.let { Notice(it) }
      }
      Column(Modifier.padding(top = 40.dp)) {
        // Ya le mostré mi código al anfitrión: solo falta su código final.
        if (g.pending?.mine?.nonce == j.nonce) {
            PrimaryButton(t("Escanear el código final", "Scan the final code"), onClick = onScanFinal)
            TextAction(t("Mostrar mi código de nuevo", "Show my code again"), onFinish)
        } else {
            Text(t("Bloqueá el celu y disfrutá la juntada.", "Lock your phone and enjoy the hangout."), color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
            HoldButton(t("Mantené apretado para cerrar", "Hold to close"), onFinish)
            if (near) Text(t("Cuando la cierren, el resultado le llega a cada uno.", "When it's closed, the result reaches everyone."),
                color = Faint, fontSize = 13.sp, lineHeight = 18.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(top = 10.dp))
            if (j.mine) TextAction(t("Mostrar el código para que se sume alguien", "Show the code so someone can join"), onShowCode)
        }
        TextAction(t("Cancelar la juntada", "Cancel the hangout"), onCancel)
      }
    }
}

@Composable
private fun RondaDone(st: Step.Done, me: String, groupName: String, open: (Sheet) -> Unit, onOk: () -> Unit, onRetry: () -> Unit) {
    val f = st.final
    val ctx = LocalContext.current
    if (f == null) {
        TopBar(t("No se pudo cerrar · $groupName", "Couldn't close · $groupName"))
        Notice((st.error?.let { "$it " } ?: "") + t("No se perdió nada: tus puntos, el pozo y la juntada siguen guardados en cada celu. " +
            "Vuelvan a cerrar la juntada y sale el mismo reparto.",
            "Nothing was lost: your points, the pot and the hangout are still saved on every phone. Close the hangout again and you'll get the same split."))
        Spacer(Modifier.height(32.dp))
        PrimaryButton(t("Volver a la juntada", "Back to the hangout"), onClick = onRetry)
        return
    }
    val rows = outcome(f).sortedByDescending { it.delta }
    val mine = rows.firstOrNull { it.id == me }
    Text("$groupName · " + f.to.date().label("EEEE d").lowercase(loc), color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 20.dp))
    if (f.from > 0) {
        val together = (togetherMs(f) / 60_000).toInt()
        val goal = (GROUP_GOAL_MS / 60_000).toInt()
        val made = together >= goal
        Text(buildAnnotatedString {
            append(if (made) t("Lo lograron", "You made it") else t("Casi", "So close"))
            withStyle(SpanStyle(color = Accent)) { append(".") }
        }, color = Sand, fontSize = 56.sp, lineHeight = 60.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-2.5).sp, modifier = Modifier.padding(top = 12.dp))
        Text(if (made) t("${duration(together)} juntos con todos los celus bloqueados. Llegaron a la meta del grupo.",
                "${duration(together)} together with every phone locked. You reached the group goal.")
            else t("${duration(together)} juntos con todos los celus bloqueados. Faltaron ${duration(goal - together)} para la meta del grupo.",
                "${duration(together)} together with every phone locked. ${duration(goal - together)} short of the group goal."),
            color = Muted, fontSize = 17.sp, lineHeight = 24.sp, modifier = Modifier.padding(top = 8.dp))
    } else Text(t("Cuenta saldada", "Settled up"), color = Sand, fontSize = 40.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-1.5).sp, modifier = Modifier.padding(top = 12.dp))

    // La figura: no lo tocó y es quien más se llevó. El que más lo agarró: quien más puso por desbloquear.
    val star = rows.filter { it.fine == 0 }.maxByOrNull { it.delta }?.takeIf { rows.size > 1 }
    val worst = rows.filter { it.fine > 0 }.maxByOrNull { it.fine }
    if (star != null || worst != null) Row(Modifier.padding(top = 24.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        star?.let { Award(t("La figura", "The star"), it.name, t("Ni lo tocó", "Didn't touch it"), dark = true) }
        worst?.let {
            Award(t("El que más lo agarró", "Picked it up most"), it.name,
                times(it.fine / UNLOCK_FINE) + " · " + if (it.id == me) t("pusiste ${it.fine}", "you put ${it.fine}") else t("puso ${it.fine}", "put ${it.fine}"), dark = false)
        }
    }

    Text(t("La juntada", "The hangout"), color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 28.dp, bottom = 6.dp))
    rows.forEachIndexed { i, o ->
        val own = o.id == me
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(if (own) Card else Color.Transparent).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text("${i + 1}", color = Muted, fontSize = 14.sp, modifier = Modifier.width(28.dp))
            Text(o.name.ifEmpty { "?" }, color = Sand, fontSize = 17.sp, fontWeight = if (own) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(points(o.delta), color = if (o.delta < 0) Muted else Sand, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
    }
    mine?.let {
        Row(Modifier.padding(top = 8.dp).heightIn(min = 44.dp).clickable(role = Role.Button) { open(Sheet.Meeting(f)) }, verticalAlignment = Alignment.CenterVertically) {
            Text(t("De dónde sale tu ${points(it.delta)}", "Where your ${points(it.delta)} comes from"), color = Sand, fontSize = 16.sp)
            LineIcon(LineIcons.NEXT, Sand, "", 16.dp)
        }
    }
    Spacer(Modifier.height(32.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f)) { OutlineButton(t("Compartir", "Share")) { shareCard(ctx, potCard(f, groupName, me)) } }
        Box(Modifier.weight(1f)) { PrimaryButton(t("Listo", "Done"), onClick = onOk) }
    }
    Spacer(Modifier.height(12.dp))
}

/** Tarjeta de un premio de la juntada: la figura en tinta, el otro en blanco. */
@Composable
private fun RowScope.Award(title: String, name: String, sub: String, dark: Boolean) = Column(
    Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(if (dark) Sand else Card).padding(16.dp),
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    val soft = if (dark) Bg.copy(alpha = 0.7f) else Muted
    Text(title, color = soft, fontSize = 14.sp)
    Box(Modifier.padding(vertical = 4.dp).size(40.dp).clip(CircleShape).background(if (dark) Accent else Track), contentAlignment = Alignment.Center) {
        Text(name.take(1).uppercase().ifEmpty { "?" }, color = if (dark) Color(0xFF121212) else Sand, fontSize = 17.sp, fontWeight = FontWeight.Bold)
    }
    Text(name.ifEmpty { "?" }, color = if (dark) Bg else Sand, fontSize = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    Text(sub, color = soft, fontSize = 14.sp, lineHeight = 19.sp)
}

internal fun why(o: Outcome) = buildList {
    if (o.share > 0) add(t("pozo +${o.share}", "pot +${o.share}"))
    if (o.bonus > 0) add(t("juntada +${o.bonus}", "hangout +${o.bonus}"))
    if (o.fine > 0) add(t("desbloqueos −${o.fine}", "unlocks −${o.fine}"))
}.joinToString(" · ").ifEmpty { t("sin cambios", "no change") }

/** Un paso de la juntada: en qué paso va, qué hacer, el QR (si hay que mostrar uno) y lo que se puede tocar. */
@Composable
private fun QrStep(
    label: String?, title: String, sub: String?, code: String?, notice: String?,
    back: String, onCancel: () -> Unit, actions: @Composable ColumnScope.() -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { Back(back, onCancel) }
        label?.let { Text(it, color = Muted, fontSize = 13.sp) }
    }
    Text(title, color = Sand, fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp,
        modifier = Modifier.padding(top = 12.dp))
    sub?.let { Text(it, color = Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 4.dp)) }
    code?.let { Box(Modifier.fillMaxWidth().padding(top = 20.dp), contentAlignment = Alignment.Center) { OffQr(it) } }
    notice?.let { Notice(it) }
    Spacer(Modifier.height(16.dp))
    Column(content = actions)
    Spacer(Modifier.height(20.dp))
}

// ---------- QR ----------

/**
 * Cámara abierta en la pantalla que lee códigos seguidos, para que el anfitrión no toque nada entre uno y otro.
 * Pide el permiso de cámara; devuelve false si no lo dieron (queda el lector de Google, que no lo necesita).
 */
@Composable
private fun ContinuousScanner(onScanned: (String) -> Unit): Boolean {
    val ctx = LocalContext.current
    var granted by remember { mutableStateOf(ctx.checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LaunchedEffect(Unit) { if (!granted) ask.launch(Manifest.permission.CAMERA) }
    if (!granted) return false
    val latest by rememberUpdatedState(onScanned)
    // El lector manda el mismo código muchas veces por segundo mientras lo tiene enfrente.
    var last by remember { mutableStateOf<String?>(null) }
    val view = remember {
        DecoratedBarcodeView(ctx).apply {
            barcodeView.decoderFactory = DefaultDecoderFactory(listOf(BarcodeFormat.QR_CODE))
            setStatusText("")
            decodeContinuous(BarcodeCallback { r -> r.text?.takeIf { it != last }?.let { last = it; latest(it) } })
        }
    }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) view.resume()
            if (e == Lifecycle.Event.ON_PAUSE) view.pause()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); view.pause() }
    }
    AndroidView({ view }, Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp).height(272.dp).clip(RoundedCornerShape(24.dp)))
    return true
}

private val QrInk = Color(0xFF111111)

/** El QR de off: estándar y lo menos denso posible (corrección M, sin logo) para que lo lean hasta las cámaras viejas. */
@Composable
private fun OffQr(text: String) {
    val m = remember(text) {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 2,
            // UTF-8: por defecto zxing usa ISO-8859-1 y el lector de Google devuelve null si hay tildes ("Martín").
            EncodeHintType.CHARACTER_SET to "UTF-8")
        QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
    }
    // Brillo al máximo mientras se muestra: con la pantalla oscura la cámara del otro no lo lee.
    val window = (LocalContext.current as? Activity)?.window
    DisposableEffect(window) {
        val before = window?.attributes?.screenBrightness
        window?.attributes = window?.attributes?.apply { screenBrightness = 1f }
        onDispose { if (before != null) window.attributes = window.attributes.apply { screenBrightness = before } }
    }
    val shape = RoundedCornerShape(24.dp)
    Box(
        Modifier.size(272.dp).clip(shape).background(Color.White).border(1.dp, Color(0x1F000000), shape).padding(20.dp)
            .semantics { contentDescription = t("Código QR de la juntada", "Hangout QR code") },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val n = m.width
            val cell = size.minDimension / n
            // Sin huecos ni redondeo ni color: con eso el lector de Google no lo encontraba.
            for (y in 0 until n) for (x in 0 until n) if (m[x, y]) drawRect(QrInk, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}
