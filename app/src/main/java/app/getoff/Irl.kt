package app.getoff

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- IRL ----------

/** En qué pantalla de IRL está este celu. */
internal sealed interface Step {
    data object Home : Step
    data class InGroup(val g: Group) : Step
    data object MyRanking : Step
    data object NewGroup : Step
    data class Inviting(val g: Group) : Step
    data class Entered(val g: Group) : Step
    /** Falta el nombre: se pide una vez, la primera que hace falta. */
    data class Name(val then: () -> Unit) : Step
    /** Quiénes están, antes de empezar. El switch off ya tiene id, para que el QR sirva. */
    data class Starting(val id: String, val group: Group?) : Step
    data class NewPerson(val id: String, val group: Group?, val from: Long, val back: Step) : Step
    data object Live : Step
    /** Cerrando: lo mío queda contado hasta `to`. */
    data class Closing(val to: Long, val me: Player) : Step
    /** Lo mismo que el cierre cercano, por QR. */
    data class PassQr(val c: Closing) : Step
    data class WhenLeft(val locks: List<LongRange>, val now: Long) : Step
    data class Result(val id: String) : Step
}

/** Las hojas de abajo que son solo de IRL. */
private enum class Ask { WHO, GROUP, ADD }

internal fun minuteNow() = System.currentTimeMillis() / 60_000 * 60_000
internal fun newCode() = java.util.UUID.randomUUID().toString().take(8)

/** Después de este rato sin nadie cerca, se pregunta cuándo se fue. */
private const val FORGOTTEN_MS = 12 * 3_600_000L

private fun Long.zoned() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault())
private fun hhmm(min: Int) = "${min / 60}:${"%02d".format(min % 60)}"
internal fun ordinal(n: Int) = if (isEs) "$n.º" else "$n" + when { n % 100 in 11..13 -> "th"; n % 10 == 1 -> "st"; n % 10 == 2 -> "nd"; n % 10 == 3 -> "rd"; else -> "th" }
private fun people(n: Int) = t(if (n == 1) "1 persona" else "$n personas", if (n == 1) "1 person" else "$n people")
private fun joinNames(names: List<String>) = if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString(", ") + t(" y ", " and ") + names.last()
private fun title(group: String) = if (group.isEmpty()) t("Switch off sin grupo", "Switch off, no group") else t("Switch off de $group", "$group switch off")
internal fun SwitchOff.title() = title(groupName)
private fun Active.title() = title(group?.name.orEmpty())
/** «diciembre», y con el año si no es este. */
private fun YearMonth.label() = format(DateTimeFormatter.ofPattern(if (year == YearMonth.now().year) "LLLL" else "LLLL yyyy", loc)).let { if (isEs) it.lowercase(loc) else it }

/** Se deja la pantalla de IRL: si hay un switch off en curso, queda el anuncio para que alguien se sume. */
internal fun restAir(ctx: Context) = Store(ctx).let { st -> st.active?.let { Air.hold(ctx, it.announce(st.myId)) } ?: Air.stop() }

/** Ya se pidió el permiso en esta apertura de la app. */
private var askedAir = false

/** `live`: abrir directo en el switch off en curso. `full`: pantallas sin pestañas. */
@Composable
internal fun IrlTab(s: Snapshot, live: Boolean, full: (Boolean) -> Unit, open: (Sheet) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    val scope = rememberCoroutineScope()
    val owner = LocalLifecycleOwner.current
    val haptic = LocalHapticFeedback.current
    val me = s.myId
    // Lo de IRL se lee y se escribe acá: esperar al resumen completo de la app se notaría.
    var book by remember { mutableStateOf(store.irl) }
    var active by remember { mutableStateOf(store.active) }
    var groups by remember { mutableStateOf(store.groups) }
    var name by remember { mutableStateOf(store.nickname.orEmpty()) }
    var step by remember { mutableStateOf<Step>(if (live && active != null) Step.Live else Step.Home) }
    var ask by remember { mutableStateOf<Ask?>(null) }
    var notice by remember { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf<Group?>(null) }
    var declined by remember { mutableStateOf(emptySet<String>()) }
    var invited by remember { mutableStateOf<Offer?>(null) }

    fun go(next: Step) { step = next; notice = null; ask = null }
    fun save(b: IrlBook) { if (b != book) { store.irl = b; book = b } }
    fun play(a: Active?) { if (a != active) { store.active = a; active = a } }
    fun named(then: () -> Unit) = if (name.isEmpty()) go(Step.Name(then)) else then()
    fun joinGroup(g: Group) { if (groups.none { it.id == g.id }) { store.addGroup(g); groups = store.groups; onChanged() } }

    // ---------- Celus cercanos ----------

    var allowed by remember { mutableStateOf(airAllowed(ctx)) }
    var bySelf by remember { mutableStateOf(false) }
    val askAir = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        allowed = airAllowed(ctx)
        // Android ya no pregunta más: queda darlo a mano.
        if (!allowed && bySelf && AIR_PERMISSIONS.none { p -> (ctx as? Activity)?.shouldShowRequestPermissionRationale(p) == true })
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)))
        bySelf = false
    }
    fun requestAir(self: Boolean = false) {
        if (allowed || AIR_PERMISSIONS.isEmpty() || (askedAir && !self)) return
        askedAir = true
        bySelf = self
        askAir.launch(AIR_PERMISSIONS)
    }
    LaunchedEffect(groups.isNotEmpty()) { if (groups.isNotEmpty()) requestAir() }

    val say = remember(step, active, book, groups, declined, name) {
        val a = active
        val closing = step as? Step.Closing ?: (step as? Step.PassQr)?.c
        val now = System.currentTimeMillis()
        nameParts(me, name) + when {
            a != null && closing != null -> listOf(a.announce(me, closing = true), done(me, a.id, closing.me))
            a != null -> listOf(a.announce(me)) + a.players.map { With(me, sid8(a.id), it.id, it.guest) }
            else -> stands(book, me, groups, monthOf(now)) + declined.map { Declined(me, it) } +
                // Lo último que cerré, por si a alguien no le llegó.
                (book.log.lastOrNull { now - it.to < FORGOTTEN_MS }?.let { l ->
                    l.players.firstOrNull { it.id == me && it.bestMin != null }?.let { p ->
                        listOf(InSession(me, l.id, groupTag(l.group), (l.from / 60_000).toInt() and 0xFFFF, closing = true, p.guest), done(me, l.id, p))
                    }
                } ?: emptyList())
        }
    }
    val saying by rememberUpdatedState(say)
    LaunchedEffect(allowed) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            allowed = airAllowed(ctx)
            while (allowed) { Air.tick(ctx, saying); delay(300) }
        }
    }
    DisposableEffect(Unit) { onDispose { restAir(ctx) } }

    val near = Air.peers.values
    LaunchedEffect(Air.peers, active == null, step) {
        if (near.isEmpty()) return@LaunchedEffect
        val now = System.currentTimeMillis()
        save(book.meet(near, me, groups, now).late(near, me))
        play(active?.hear(near, me, book.people))
        val free = active == null && (step is Step.Home || step is Step.InGroup || step is Step.MyRanking || step is Step.Starting)
        if (!free) invited = null
        else offer(near, me, groups, book.people, declined + book.log.map { it.id } + listOfNotNull((step as? Step.Starting)?.id), now)?.let {
            if (invited == null) { invited = it; haptic.performHapticFeedback(HapticFeedbackType.LongPress) }
            else if (invited?.id == it.id) invited = it
        }
    }

    // ---------- Acciones ----------

    fun start(g: Group?) = named { requestAir(); go(Step.Starting(newCode(), g)) }
    fun enter(id: String, g: Group?, from: Long, guest: Boolean, players: List<Player>) {
        if (g != null && !guest) joinGroup(g)
        val now = System.currentTimeMillis()
        invited = null
        play(Active(id, g, minOf(from, now), now, guest, players.filter { it.id != me }))
        requestAir()
        go(Step.Live)
        onChanged()
    }
    /** Cuenta lo mío hasta `to`. */
    fun count(to: Long, then: (Active, Player) -> Unit) = scope.launch {
        val a = active ?: return@launch
        val best = bestStretchMin(withContext(Dispatchers.Default) { lockedBetween(ctx, a.since, to) })
        then(a, book.me(a.closed(to, Player(me, name)), me, name, best, a.guest))
    }
    /** Anota el switch off y termina. */
    fun finish(to: Long, mine: Player, next: (SwitchOff) -> Step) {
        val done = (active ?: return).closed(to, mine)
        store.record(done)
        book = store.irl
        play(null)
        go(next(done))
        onChanged()
    }
    fun onScanned(raw: String) {
        val now = System.currentTimeMillis()
        val a = active
        notice = when (val c = decodeSo(raw)) {
            null -> if (otherVersion(raw)) t("Ese QR es de otra versión de Off. Actualicen la app y vuelvan a escanear.", "That QR is from another version of Off. Update the app and scan again.")
                else t("Ese QR no es de off.", "That QR isn't from off.")
            is GroupCode -> {
                val known = groups.any { it.id == c.group.id }
                joinGroup(c.group)
                if (c.from != me) save(book.know(c.from, c.name, now, c.group.id))
                return if (known) go(Step.InGroup(c.group)) else go(Step.Entered(c.group))
            }
            is JoinCode -> when {
                a?.id == c.id -> t("Ya estás en ese switch off.", "You're already in that switch off.")
                a != null -> t("Ya estás en un switch off. Cerralo antes de sumarte a otro.", "You're already in a switch off. Close it before joining another.")
                book.log.any { it.id == c.id } -> t("Ese switch off ya terminó.", "That switch off is over.")
                else -> return named {
                    save(book.know(c.by, c.name, now, if (c.guest) "" else c.group?.id.orEmpty()))
                    enter(c.id, c.group, c.from, c.guest, listOf(Player(c.by, c.name)))
                }
            }
            is CloseCode -> when {
                a?.id == c.s.id -> {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    play(a.copy(players = mergePlayers(a.players, c.s.players.filter { it.id != me }, me)))
                    null
                }
                book.log.any { it.id == c.s.id } -> { save(book.add(c.s, me)); return go(Step.Result(c.s.id)) }
                else -> t("Ese QR es de otro switch off.", "That QR is from another switch off.")
            }
        }
    }
    val zxing = rememberLauncherForActivityResult(ScanContract()) { r -> r.contents?.let(::onScanned) }
    // El lector de Google (sin permiso de cámara). Sin Play Services o sin el módulo descargado falla y se usa zxing.
    fun scan() {
        ask = null
        val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).enableAutoZoom().build()
        GmsBarcodeScanning.getClient(ctx, options).startScan()
            .addOnSuccessListener { b -> b.rawValue?.let(::onScanned) }
            .addOnFailureListener {
                zxing.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("").setBeepEnabled(false).setOrientationLocked(false))
            }
    }

    // Mucho rato y nadie del switch off cerca: seguramente se fue y no avisó.
    LaunchedEffect(active?.id, step == Step.Live) {
        val a = active ?: return@LaunchedEffect
        if (step != Step.Live) return@LaunchedEffect
        delay(10_000)
        val now = System.currentTimeMillis()
        if (now - a.from > FORGOTTEN_MS && Air.peers.values.none { it.session?.sid == a.id })
            go(Step.WhenLeft(withContext(Dispatchers.Default) { lockedBetween(ctx, a.since, now) }, now))
    }

    // ---------- Pantallas ----------

    fun back() = go(when (val st = step) {
        is Step.Inviting -> Step.InGroup(st.g)
        is Step.NewPerson -> st.back
        is Step.Closing, is Step.WhenLeft -> Step.Live
        is Step.PassQr -> st.c
        else -> Step.Home
    })
    BackHandler(step != Step.Home) { back() }
    val tabs = step is Step.Home || step is Step.InGroup || step is Step.MyRanking
    DisposableEffect(tabs) { full(!tabs); onDispose { full(false) } }

    val month = YearMonth.now()
    val begin: @Composable (() -> Unit) -> Unit = { onStart ->
        active?.let { SwitchOffBar(it) { go(Step.Live) } } ?: PrimaryButton(t("Empezar un switch off", "Start a switch off"), dot = Accent, onClick = onStart)
    }
    when (val st = step) {
        Step.Home -> Page(
            top = {
                Text("IRL", color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Pill(t("Cómo funciona", "How it works")) { open(Sheet.IrlRules) }
            },
            bottom = { begin { ask = Ask.WHO } },
        ) {
            notice?.let { Notice(it) }
            // Un mes nuevo sin switch offs muestra cómo terminó el anterior.
            val shown = book.months().lastOrNull { m -> book.mine(Scope(month = m), me) > 0 }
            if (shown == null) Text(t("1 punto cada $MIN_PER_IRL_POINT minutos juntos sin tocar el celu", "1 point for every $MIN_PER_IRL_POINT minutes together without touching your phone"),
                color = Sand, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp, modifier = Modifier.padding(top = 24.dp, bottom = 20.dp))
            else {
                val rank = book.ranking(Scope(month = shown), me, name)
                Column(Modifier.padding(top = 16.dp).fillMaxWidth().clickable(role = Role.Button) { go(Step.MyRanking) }) {
                    Row {
                        Text(t("Tu ranking en ${shown.label()}", "Your ranking in ${shown.label()}"), color = Muted, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        Text("›", color = Faint, fontSize = 16.sp)
                    }
                    Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(ordinal(rank.first { it.id == me }.pos), color = Sand, fontSize = 96.sp, lineHeight = 96.sp, fontWeight = FontWeight.SemiBold,
                            letterSpacing = (-5).sp, maxLines = 1, modifier = Modifier.alignByBaseline())
                        Text(t("de ${people(rank.size)}", "of ${people(rank.size)}"), color = Muted, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.alignByBaseline())
                    }
                }
            }
            Row(Modifier.padding(top = 20.dp).fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(t("Grupos", "Groups"), color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
                if (groups.isNotEmpty()) Box(Modifier.size(44.dp).offset(x = 5.dp).clip(CircleShape).clickable(role = Role.Button) { ask = Ask.ADD }
                    .semantics { contentDescription = t("Agregar un grupo", "Add a group") }, contentAlignment = Alignment.Center) {
                    val ink = Sand
                    Canvas(Modifier.size(34.dp).border(1.5.dp, ink, CircleShape).padding(11.dp)) {
                        drawLine(ink, Offset(center.x, 0f), Offset(center.x, size.height), 1.8.dp.toPx())
                        drawLine(ink, Offset(0f, center.y), Offset(size.width, center.y), 1.8.dp.toPx())
                    }
                }
            }
            if (groups.isEmpty()) OutlineButton(t("Nuevo grupo", "New group")) { ask = Ask.ADD }
            groups.recent(book).forEach { g ->
                val rank = book.ranking(Scope(g.id), me, name)
                val last = book.log.lastOrNull { it.group == g.id }
                ListRow(g.name, people(rank.size) + (last?.let { t(" · último ${ago(it.to)}", " · last ${ago(it.to)}") } ?: ""),
                    rank.first { it.id == me }.takeIf { it.points > 0 }?.let { ordinal(it.pos) }.orEmpty()) { go(Step.InGroup(g)) }
            }
        }
        is Step.InGroup -> {
            var monthly by remember { mutableStateOf(false) }
            val rank = book.ranking(Scope(st.g.id, month.takeIf { monthly }), me, name)
            Page(top = {
                Back("IRL", ::back)
                Pill(t("Compartir", "Share")) { shareCard(ctx, rankCard(if (monthly) t("${st.g.name} en ${month.label()}", "${st.g.name} in ${month.label()}") else t("Ranking de ${st.g.name}", "${st.g.name} ranking"), rank, me)) }
                Pill(t("Invitar", "Invite")) { named { go(Step.Inviting(st.g)) } }
            }, title = st.g.name, bottom = { begin { start(st.g) } }) {
                Row(Modifier.padding(top = 12.dp, bottom = 6.dp).fillMaxWidth().clip(CircleShape).background(Track)) {
                    listOf(t("Siempre", "All time") to false, t("Este mes", "This month") to true).forEach { (label, m) ->
                        Box(Modifier.weight(1f).height(44.dp).clip(CircleShape).background(if (monthly == m) Sand else Color.Transparent)
                            .selectable(monthly == m, role = Role.Tab) { monthly = m }, contentAlignment = Alignment.Center) {
                            Text(label, color = if (monthly == m) Bg else Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                if (rank.isEmpty()) Text(t("Todavía nadie sumó este mes.", "Nobody has scored this month yet."), color = Muted, fontSize = 15.sp, modifier = Modifier.padding(vertical = 20.dp))
                rank.forEach { r -> RankRow(r, "", r.id == me) }
                BottomPill(t("Salir del grupo", "Leave group")) { leaving = st.g }
            }
        }
        Step.MyRanking -> {
            val months = (book.months() + month).distinct().sorted()
            var shown by remember { mutableStateOf(months.last { m -> m == month || book.mine(Scope(month = m), me) > 0 }) }
            // Un mes nuevo sin switch offs abre en el anterior, igual que la portada.
            LaunchedEffect(Unit) { if (book.mine(Scope(month = month), me) == 0) months.lastOrNull { book.mine(Scope(month = it), me) > 0 }?.let { shown = it } }
            val rank = book.ranking(Scope(month = shown), me, name)
            Page(top = {
                Back("IRL", ::back)
                Pill(t("Compartir", "Share")) { shareCard(ctx, rankCard(t("Mi ranking en ${shown.label()}", "My ranking in ${shown.label()}"), rank, me)) }
            }, title = t("Tu ranking", "Your ranking")) {
                val i = months.indexOf(shown)
                Row(Modifier.padding(top = 12.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Arrow(LineIcons.BACK, t("Mes anterior", "Previous month"), i > 0, -11) { shown = months[i - 1] }
                    Text(shown.label().replaceFirstChar { it.uppercase() }, color = Sand, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
                    Arrow(LineIcons.NEXT, t("Mes siguiente", "Next month"), i < months.lastIndex, 11) { shown = months[i + 1] }
                }
                if (rank.isEmpty()) Text(t("Todavía nadie sumó este mes.", "Nobody has scored this month yet."), color = Muted, fontSize = 15.sp, modifier = Modifier.padding(vertical = 20.dp))
                rank.forEach { r ->
                    val shared = groups.filter { r.id in book.standings[Scope(it.id)].orEmpty() }.map { it.name }
                    RankRow(r, if (r.id == me) "" else (if (shared.isEmpty()) t("Sin grupo", "No group") else joinNames(shared)) + t(" · visto ${ago(r.seen)}", " · seen ${ago(r.seen)}"), r.id == me)
                }
            }
        }
        Step.NewGroup -> {
            var text by remember { mutableStateOf("") }
            Page(top = { Back("IRL", ::back) }, title = t("Nuevo grupo", "New group")) {
                Spacer(Modifier.height(20.dp))
                NameField(text, t("Nombre", "Name")) { text = it }
                Spacer(Modifier.height(16.dp))
                PrimaryButton(t("Crear grupo", "Create group"), enabled = cleanName(text).isNotEmpty()) {
                    val g = Group(newCode(), cleanName(text))
                    named { joinGroup(g); go(Step.Inviting(g)) }
                }
            }
        }
        is Step.Name -> {
            var text by remember { mutableStateOf("") }
            Page(top = { Back("IRL", ::back) }, title = t("¿Cómo te llamamos?", "What should we call you?")) {
                Spacer(Modifier.height(20.dp))
                NameField(text, t("Tu nombre", "Your name")) { text = it }
                Spacer(Modifier.height(16.dp))
                PrimaryButton(t("Listo", "Done"), enabled = cleanName(text).isNotEmpty()) {
                    name = cleanName(text)
                    store.nickname = name
                    onChanged()
                    st.then()
                }
            }
        }
        is Step.Inviting -> Page(top = { Back(st.g.name, ::back) }, title = t("Invitar a ${st.g.name}", "Invite to ${st.g.name}"), bottom = {
            PrimaryButton(t("Listo", "Done"), onClick = ::back)
            BottomPill(t("Mandar link de la app", "Send app link")) { shareInvite(ctx, Invite(st.g, name)) }
        }) { OffQr(encode(GroupCode(st.g, me, name))) }
        is Step.Entered -> {
            val rank = book.ranking(Scope(st.g.id), me, name)
            Page(top = { Back("IRL", ::back) }, title = t("Entraste a ${st.g.name}", "You joined ${st.g.name}"), bottom = { PrimaryButton(t("Listo", "Done")) { go(Step.InGroup(st.g)) } }) {
                Text(people(rank.size), color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
                rank.sortedBy { it.id == me }.forEach { ListRow(if (it.id == me) t("Vos", "You") else it.name) }
            }
        }
        is Step.Starting -> {
            var off by remember { mutableStateOf(emptySet<String>()) }
            // Con un grupo, los del grupo; sin grupo, quienes ya conozco. Quien entró con el QR, siempre.
            val here = near.filter { p ->
                p.session?.sid == st.id || (!p.busy && if (st.group != null) groupTag(st.group.id) in p.stands else p.id in book.people)
            }.map { Player(it.id, it.name.ifEmpty { book.people[it.id]?.name.orEmpty() }, guest = it.session?.takeIf { x -> x.sid == st.id }?.guest == true) }
                .filter { it.name.isNotEmpty() }.sortedBy { it.name.lowercase() }
            val inside = here.filter { it.id !in off }
            Page(top = { Back("IRL", ::back) }, title = title(st.group?.name.orEmpty()), bottom = {
                PrimaryButton(t("Empezar", "Start"), dot = Accent) {
                    val now = minuteNow()
                    play(Active(st.id, st.group, now, now, false, inside))
                    go(Step.Live)
                    onChanged()
                }
                BottomPill(t("Sumar a alguien nuevo", "Add someone new")) { go(Step.NewPerson(st.id, st.group, minuteNow(), st)) }
            }) {
                Section(st.group?.name ?: t("Cerca", "Nearby"), people(inside.size + 1))
                ListRow(t("Vos", "You"))
                here.forEach { p ->
                    val on = p.id !in off
                    Column {
                        Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).toggleable(on, role = Role.Checkbox) { off = if (it) off - p.id else off + p.id }, verticalAlignment = Alignment.CenterVertically) {
                            Text(p.name, color = if (on) Sand else Muted, fontSize = 15.sp, modifier = Modifier.weight(1f))
                            if (p.guest) Text(t("de visita", "guest"), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(end = 12.dp))
                            Box(Modifier.size(24.dp).clip(CircleShape).then(if (on) Modifier.background(Sand) else Modifier.border(1.5.dp, Muted, CircleShape)), contentAlignment = Alignment.Center) {
                                if (on) LineIcon(LineIcons.CHECK, Bg, "", 16.dp)
                            }
                        }
                        Rule()
                    }
                }
                val (status, fix) = when {
                    AIR_PERMISSIONS.isEmpty() -> t("En este celu, los demás se suman con el QR.", "On this phone, others join with the QR.") to null
                    !allowed -> t("Falta el permiso para ver celus cercanos ›", "Permission needed to see nearby phones ›") to { requestAir(self = true) }
                    Air.missing != null -> "${Air.missing} ›" to {
                        ctx.startActivity(Intent(if (Air.missing == t("Prendé Bluetooth", "Turn on Bluetooth")) Settings.ACTION_BLUETOOTH_SETTINGS else Settings.ACTION_LOCATION_SOURCE_SETTINGS))
                    }
                    st.group != null -> t("Buscando a la gente de ${st.group.name}…", "Looking for people in ${st.group.name}…") to null
                    else -> t("Buscando a quien tenga IRL abierto…", "Looking for people with IRL open…") to null
                }
                Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).then(if (fix != null) Modifier.clickable(role = Role.Button, onClick = fix) else Modifier),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(8.dp).border(1.5.dp, Accent, CircleShape))
                    Text(status, color = if (fix != null) Sand else Muted, fontSize = 15.sp)
                }
            }
        }
        is Step.NewPerson -> {
            var guest by remember { mutableStateOf(false) }
            Page(top = { Back(t("Volver", "Back"), ::back) }, title = t("Sumar a alguien nuevo", "Add someone new"), bottom = { PrimaryButton(t("Listo", "Done"), onClick = ::back) }) {
                OffQr(encode(JoinCode(st.id, st.group, st.from, me, name, guest)))
                // De visita no puedo meter a nadie en un grupo que no es mío.
                if (st.group != null && active?.guest != true) {
                    Section(t("Entra", "Joins"))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(t("A ${st.group.name}", st.group.name) to false, t("De visita", "As a guest") to true).forEach { (label, g) ->
                            Box(Modifier.height(44.dp).clip(CircleShape).background(if (guest == g) Sand else Color.Transparent).border(1.5.dp, Sand, CircleShape)
                                .selectable(guest == g, role = Role.RadioButton) { guest = g }.padding(horizontal = 18.dp), contentAlignment = Alignment.Center) {
                                Text(label, color = if (guest == g) Bg else Sand, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            }
                        }
                    }
                } else if (st.group != null) LaunchedEffect(Unit) { guest = true }
            }
        }
        Step.Live -> active?.let { a ->
            Live(a, someoneClosing = near.any { it.doneIn(a.id) != null }, onBack = ::back,
                onClose = { val to = System.currentTimeMillis(); count(to) { _, p -> go(Step.Closing(to, p)) } },
                onLeave = { val to = System.currentTimeMillis(); count(to) { _, p -> finish(to, p) { Step.Home } } },
                onLeftBefore = { locks -> go(Step.WhenLeft(locks, System.currentTimeMillis())) },
                onAdd = { go(Step.NewPerson(a.id, a.group, a.from, Step.Live)) })
        } ?: LaunchedEffect(Unit) { go(Step.Home) }
        is Step.WhenLeft -> active?.let { a ->
            // De entrada, la última vez que desbloqueó en las primeras 12 horas.
            var at by remember { mutableStateOf(if (st.now - a.from < FORGOTTEN_MS) st.now else st.locks.map { it.last }.lastOrNull { it <= a.from + FORGOTTEN_MS } ?: st.now) }
            val best = bestStretchMin(st.locks.filter { it.first < at }.map { it.first..minOf(it.last, at) })
            Page(top = { Back(t("Volver", "Back"), ::back) }, title = t("¿Cuándo te fuiste?", "When did you leave?"),
                bottom = { PrimaryButton(t("Listo", "Done")) { count(at) { _, p -> finish(at, p) { Step.Home } } } }) {
                Row(Modifier.padding(top = 32.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RoundButton("−", t("10 minutos antes", "10 minutes earlier")) { at = maxOf(a.since, at - 600_000) }
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(clock(at), color = Sand, fontSize = 64.sp, lineHeight = 68.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-3).sp, maxLines = 1)
                        Text(ago(at), color = Muted, fontSize = 15.sp)
                    }
                    RoundButton("+", t("10 minutos después", "10 minutes later")) { at = minOf(st.now, at + 600_000) }
                }
                Text(pointsText(irlPoints(best)), color = Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 20.dp).fillMaxWidth())
            }
        } ?: LaunchedEffect(Unit) { go(Step.Home) }
        is Step.Closing -> active?.let { a ->
            val (ready, missing) = a.players.partition { it.bestMin != null }
            // Están todos: va solo al resultado. Un momento antes, para que se vea.
            LaunchedEffect(missing.isEmpty() && ready.isNotEmpty()) {
                if (missing.isEmpty() && ready.isNotEmpty()) { delay(1_500); finish(st.to, st.me) { Step.Result(it.id) } }
            }
            Page(top = { Back(t("Volver", "Back"), ::back) }, title = t("Cerrar el switch off", "Close the switch off"), bottom = {
                if (missing.isNotEmpty() || ready.isEmpty()) {
                    PrimaryButton(t("Cerrar switch off", "Close switch off")) { finish(st.to, st.me) { Step.Result(it.id) } }
                    BottomPill(t("Usar QR", "Use QR")) { go(Step.PassQr(st)) }
                }
            }) {
                Section(t("Ya están", "Here"), t("${ready.size + 1} de ${a.players.size + 1}", "${ready.size + 1} of ${a.players.size + 1}"))
                ListRow(t("Vos", "You"))
                ready.forEach { ListRow(it.name, if (it.guest) t("De visita", "Guest") else "") }
                if (missing.isNotEmpty()) {
                    Section(t("Falta", "Missing"))
                    missing.forEach { ListRow(it.name) }
                }
            }
        } ?: LaunchedEffect(Unit) { go(Step.Home) }
        is Step.PassQr -> active?.let { a ->
            Page(top = { Back(t("Volver", "Back"), ::back) }, title = t("Cerrar con QR", "Close with QR"), bottom = {
                PrimaryButton(t("Escanear el QR de otra persona", "Scan someone else's QR")) { scan() }
            }) {
                OffQr(encode(CloseCode(a.closed(st.c.to, st.c.me))))
                notice?.let { Notice(it) }
                val ready = a.players.filter { it.bestMin != null }
                if (ready.isNotEmpty()) Section(t("Ya están", "Here"))
                ready.forEach { ListRow(it.name) }
            }
        } ?: LaunchedEffect(Unit) { go(Step.Home) }
        is Step.Result -> book.log.firstOrNull { it.id == st.id }?.let { r ->
            Page(top = {
                Text("${r.from.zoned().toLocalDate().label("EEEE d")} · " + t("${clock(r.from)} a ${clock(r.to)}", "${clock(r.from)} to ${clock(r.to)}"), color = Muted, fontSize = 15.sp)
            }, title = t("Resultado", "Result")) {
                Text(r.title(), color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 6.dp, bottom = 8.dp))
                val rows = r.result()
                val top = rows.maxOf { it.bestMin ?: 0 }.coerceAtLeast(1)
                rows.forEach { p ->
                    Row(Modifier.padding(top = 18.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.weight(1f).alignByBaseline(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(if (p.id == me) t("Vos", "You") else p.name, color = if (p.bestMin == null) Muted else Sand, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                fontWeight = if (p.id == me) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f, fill = false).alignByBaseline())
                            if (p.guest) Text(t("de visita", "guest"), color = Muted, fontSize = 14.sp, modifier = Modifier.alignByBaseline())
                        }
                        Text(p.bestMin?.let(::duration) ?: t("se fue antes", "left early"), color = Muted, fontSize = 14.sp, modifier = Modifier.alignByBaseline())
                        if (p.bestMin != null) Text("+${p.points}", color = Sand, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.width(44.dp).alignByBaseline())
                    }
                    if (p.bestMin != null) Bar(p.bestMin.toFloat() / top, if (p.id == me) Accent else Sand)
                }
                Spacer(Modifier.height(24.dp))
                PrimaryButton(t("Listo", "Done")) { go(Step.Home) }
                Spacer(Modifier.height(12.dp))
                OutlineButton(t("Compartir", "Share")) { shareCard(ctx, resultCard(r, me)) }
            }
        } ?: LaunchedEffect(Unit) { go(Step.Home) }
    }

    // ---------- Hojas ----------

    ask?.let { a ->
        BottomSheet({ ask = null }, when (a) {
            Ask.WHO -> t("Empezar un switch off", "Start a switch off")
            Ask.GROUP -> t("Elegir grupo", "Choose a group")
            Ask.ADD -> t("Agregar un grupo", "Add a group")
        }) {
            when (a) {
                Ask.WHO -> {
                    // Con un solo grupo no hay nada que elegir.
                    val only = groups.singleOrNull()
                    if (only != null) ListRow(t("Con ${only.name}", "With ${only.name}")) { start(only) }
                    else if (groups.isNotEmpty()) ListRow(t("Con un grupo", "With a group")) { ask = Ask.GROUP }
                    ListRow(t("Sin grupo", "No group"), t("Suma en Tu ranking", "Counts in Your ranking")) { start(null) }
                    ListRow(t("Escanear un QR", "Scan a QR"), t("Para sumarte al de otra persona", "To join someone else's"), onClick = ::scan)
                }
                Ask.GROUP -> {
                    Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) { groups.recent(book).forEach { g -> ListRow(g.name) { start(g) } } }
                    Spacer(Modifier.height(20.dp))
                    OutlineButton(t("Volver", "Back")) { ask = Ask.WHO }
                }
                Ask.ADD -> {
                    ListRow(t("Crear un grupo", "Create a group")) { go(Step.NewGroup) }
                    ListRow(t("Escanear un QR", "Scan a QR"), t("Para entrar al grupo de otra persona", "To join someone else's group"), onClick = ::scan)
                }
            }
        }
    }
    invited?.let { o ->
        val no = { declined = declined + o.id; invited = null }
        BottomSheet(no, title(o.group?.name.orEmpty())) {
            val names = o.players.map { it.name }.filter { it.isNotEmpty() }
            if (names.isNotEmpty()) Text(joinNames(names), color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
            Spacer(Modifier.height(24.dp))
            PrimaryButton(t("Sumarme", "Join"), dot = Accent) { named { enter(o.id, o.group, o.from, guest = false, o.players) } }
            Spacer(Modifier.height(12.dp))
            OutlineButton(t("Ahora no", "Not now"), no)
        }
    }
    leaving?.let { g ->
        AlertDialog(
            onDismissRequest = { leaving = null },
            containerColor = SheetBg,
            title = { Text(t("¿Salir de ${g.name}?", "Leave ${g.name}?"), color = Sand, fontWeight = FontWeight.SemiBold) },
            text = { Text(t("Se borra su ranking de este celu. Tus puntos quedan.", "Its ranking is deleted from this phone. Your points stay."), color = Body) },
            confirmButton = { TextButton({
                store.leaveGroup(g.id)
                groups = store.groups
                book = store.irl
                leaving = null
                go(Step.Home)
                onChanged()
            }) { Text(t("Salir", "Leave"), color = Sand, fontWeight = FontWeight.SemiBold) } },
            dismissButton = { TextButton({ leaving = null }) { Text(t("Cancelar", "Cancel"), color = Muted) } },
        )
    }
}

/** El último que jugó, primero. */
private fun List<Group>.recent(book: IrlBook) = sortedByDescending { g -> book.log.lastOrNull { it.group == g.id }?.to ?: 0 }

private fun pointsText(n: Int) = t(if (n == 1) "+1 punto" else "+$n puntos", if (n == 1) "+1 point" else "+$n points")

// ---------- En curso ----------

/** Mis tramos sin desbloquear en este switch off. Null: todavía no se leyeron. */
@Composable
private fun stretches(a: Active): State<List<LongRange>?> {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    return produceState<List<LongRange>?>(null, a.id) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                value = withContext(Dispatchers.Default) { lockedBetween(ctx, a.since, System.currentTimeMillis()) }
                delay(30_000)
            }
        }
    }
}

/** El switch off en curso, visto desde el resto de la app. */
@Composable
internal fun SwitchOffBar(a: Active, onClick: () -> Unit) {
    val locks by stretches(a)
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(20.dp)).background(Color(0xFF0B0B0B)).border(1.dp, Line, RoundedCornerShape(20.dp))
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
        Text(a.title(), color = DarkPalette.ink, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        locks?.let { Text(hhmm(bestStretchMin(it)), color = DarkPalette.ink, fontSize = 20.sp, fontWeight = FontWeight.SemiBold) }
        Text("›", color = DarkPalette.muted, fontSize = 16.sp)
    }
}

private enum class Confirm { CLOSE, LEAVE }

@Composable
private fun Live(a: Active, someoneClosing: Boolean, onBack: () -> Unit, onClose: () -> Unit, onLeave: () -> Unit, onLeftBefore: (List<LongRange>) -> Unit, onAdd: () -> Unit) = Night {
    val locks by stretches(a)
    var confirm by remember { mutableStateOf<Confirm?>(null) }
    // Alguien ya está cerrando: se pregunta sin tener que buscar el botón.
    LaunchedEffect(someoneClosing) { if (someoneClosing) confirm = Confirm.CLOSE }
    val best = bestStretchMin(locks.orEmpty())
    Page(top = {
        Back("IRL", onBack)
        Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
        Text(a.title(), color = Sand, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }, bottom = {
        when (confirm) {
            null -> {
                Text(if (locks.isNullOrEmpty()) t("Bloqueá el celu para empezar.", "Lock your phone to start.") else t("Al bloquear el celu empieza otro tramo.", "Lock your phone to start another stretch."),
                    color = Muted, fontSize = 15.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
                PrimaryButton(t("Cerrar con los demás", "Close with everyone")) { confirm = Confirm.CLOSE }
                Spacer(Modifier.height(12.dp))
                OutlineButton(t("Me voy antes", "I'm leaving early")) { confirm = Confirm.LEAVE }
                BottomPill(t("Sumar a alguien nuevo", "Add someone new"), onAdd)
            }
            else -> Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(20.dp)) {
                val leave = confirm == Confirm.LEAVE
                val n = irlPoints(best)
                Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (leave) t("¿Te vas?", "Leaving?") else t("¿Cerrar el switch off?", "Close the switch off?"), color = Sand, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Box(Modifier.size(44.dp).offset(x = 12.dp).clip(CircleShape).clickable(role = Role.Button) { confirm = null }, contentAlignment = Alignment.Center) {
                        LineIcon(LineIcons.CLOSE, Sand, if (leave) t("Me quedo", "Stay") else t("Seguir", "Keep going"), 22.dp)
                    }
                }
                Text(if (!leave) t("Se cuentan los puntos y deja de sumar.", "Points are counted and it stops adding up.")
                    else if (n == 0) t("Los demás siguen.", "The others keep going.")
                    else (if (n == 1) t("Te llevás tu punto. ", "You keep your point. ") else t("Te llevás tus $n puntos. ", "You keep your $n points. ")) +
                        if (n == 1) t("Los demás siguen, y lo ven cuando se vuelvan a cruzar.", "The others keep going, and see it next time you meet.")
                        else t("Los demás siguen, y los ven cuando se vuelvan a cruzar.", "The others keep going, and see them next time you meet."),
                    color = Body, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 10.dp, bottom = 16.dp))
                PrimaryButton(if (leave) t("Sí, me voy", "Yes, I'm leaving") else t("Sí, cerrar", "Yes, close"), onClick = if (leave) onLeave else onClose)
                if (leave) BottomPill(t("Me fui hace un rato", "I left a while ago")) { onLeftBefore(locks.orEmpty()) }
            }
        }
    }) {
        Text(t("Tu mejor tramo", "Your best stretch"), color = Muted, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 28.dp))
        Text(hhmm(best), color = Sand, fontSize = 128.sp, lineHeight = 132.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-6).sp, maxLines = 1, softWrap = false)
        Text(pointsText(irlPoints(best)), color = Accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
        // El más largo y los dos últimos, del más nuevo al más viejo.
        val all = locks.orEmpty().filter { it.last - it.first >= 60_000 }
        val longest = all.maxByOrNull { it.last - it.first } ?: return@Page
        Section(t("Tus tramos", "Your stretches"), t("vale el más largo", "the longest counts"))
        ((all - setOf(longest)).takeLast(2) + setOf(longest)).sortedByDescending { it.first }.forEach { r ->
            val top = r == longest
            val min = ((r.last - r.first) / 60_000).toInt()
            Row(Modifier.padding(top = 10.dp)) {
                Text(t("${clock(r.first)} a ${clock(r.last)}", "${clock(r.first)} to ${clock(r.last)}"), color = if (top) Sand else Muted, fontSize = 16.sp, modifier = Modifier.weight(1f))
                Text(duration(min), color = if (top) Sand else Muted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            }
            Bar(min.toFloat() / best.coerceAtLeast(1), if (top) Accent else Faint)
        }
    }
}

// ---------- Piezas ----------

/** Una pantalla de IRL: arriba volver y acciones, el título, lo que se desplaza y abajo, siempre en el mismo lugar, el botón. */
@Composable
private fun Page(top: @Composable RowScope.() -> Unit, title: String? = null, bottom: @Composable ColumnScope.() -> Unit = {}, body: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.fillMaxSize().padding(start = 24.dp, end = 24.dp, top = 8.dp, bottom = 16.dp)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), content = top)
        title?.let { Text(it, color = Sand, fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.8).sp, modifier = Modifier.padding(top = 8.dp)) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 12.dp), content = body)
        bottom()
    }

@Composable
private fun RowScope.Back(text: String, onClick: () -> Unit) = Box(Modifier.weight(1f)) {
    Text("‹ $text", color = Muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
        modifier = Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 12.dp))
}

/** Acción secundaria: borde fino, para que se vea que es un botón. */
@Composable
private fun Pill(text: String, onClick: () -> Unit) = Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
    Text(text, color = Sand, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.border(1.5.dp, Sand, CircleShape).padding(horizontal = 14.dp, vertical = 8.dp))
}

@Composable
private fun BottomPill(text: String, onClick: () -> Unit) = Box(Modifier.padding(top = 8.dp).fillMaxWidth(), contentAlignment = Alignment.Center) { Pill(text, onClick) }

@Composable
private fun Rule() = Box(Modifier.fillMaxWidth().height(1.dp).background(Line))

@Composable
private fun Section(title: String, right: String = "") = Row(Modifier.padding(top = 24.dp, bottom = 6.dp).fillMaxWidth()) {
    Text(title, color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
    Text(right, color = Muted, fontSize = 13.sp)
}

@Composable
private fun ListRow(title: String, sub: String = "", value: String = "", onClick: (() -> Unit)? = null) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, color = Sand, fontSize = 15.sp)
            if (sub.isNotEmpty()) Text(sub, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        if (value.isNotEmpty()) Text(value, color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        if (onClick != null) Text("›", color = Faint, fontSize = 16.sp)
    }
    Rule()
}

@Composable
private fun RankRow(r: Rank, sub: String, mine: Boolean) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("${r.pos}", color = Muted, fontSize = 15.sp, modifier = Modifier.width(22.dp))
        Column(Modifier.weight(1f)) {
            Text(if (mine) t("Vos", "You") else r.name.ifEmpty { "?" }, color = Sand, fontSize = 15.sp, fontWeight = if (mine) FontWeight.SemiBold else FontWeight.Normal)
            if (sub.isNotEmpty()) Text(sub, color = Muted, fontSize = 13.sp, lineHeight = 18.sp)
        }
        Text(thousands(r.points), color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    Rule()
}

@Composable
private fun Bar(fill: Float, color: Color) = Box(Modifier.padding(top = 6.dp).fillMaxWidth().height(12.dp).clip(CircleShape).background(Track)) {
    Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).fillMaxHeight().clip(CircleShape).background(color))
}

@Composable
private fun Arrow(icon: LineIcons, label: String, enabled: Boolean, shift: Int, onClick: () -> Unit) =
    Box(Modifier.size(44.dp).offset(x = shift.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        LineIcon(icon, if (enabled) Sand else Dim, label, 22.dp)
    }

/** Aviso o error: caja suave con texto en el color de error. */
@Composable
private fun Notice(text: String) = Text(text, color = ErrFg, fontSize = 14.sp, lineHeight = 20.sp,
    modifier = Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(ErrBg).padding(horizontal = 14.dp, vertical = 12.dp))

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BottomSheet(onDismiss: () -> Unit, title: String, content: @Composable ColumnScope.() -> Unit) =
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = SheetBg) {
        Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = 28.dp)) {
            Text(title, color = Sand, fontSize = 28.sp, lineHeight = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, modifier = Modifier.padding(bottom = 8.dp))
            content()
        }
    }

// ---------- QR ----------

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
        Modifier.padding(top = 24.dp).fillMaxWidth().height(294.dp).clip(shape).background(Color.White).border(1.dp, Color(0x1F000000), shape)
            .semantics { contentDescription = t("Código QR", "QR code") },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(254.dp)) {
            val n = m.width
            val cell = size.minDimension / n
            // Sin huecos ni redondeo ni color: con eso el lector de Google no lo encontraba.
            for (y in 0 until n) for (x in 0 until n) if (m[x, y]) drawRect(QrInk, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
        }
    }
}
