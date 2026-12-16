package app.getoff

import android.Manifest
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ---------- Onboarding ----------

private const val PERMISSION = 1
private const val NAME = 2

/** Pide permiso para avisar, la primera vez que hace falta: al empezar una sesión o una juntada. */
@Composable
internal fun askNotifications(): () -> Unit {
    val ctx = LocalContext.current
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            ask.launch(Manifest.permission.POST_NOTIFICATIONS)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Onboarding(access: Boolean, onDone: (tab: Int) -> Unit) {
    val ctx = LocalContext.current
    val store = remember { Store(ctx) }
    var name by remember { mutableStateOf(store.nickname.orEmpty()) }
    // Si se instaló desde una invitación, hay una última página que la muestra; al aceptar entra al grupo.
    var invited by remember { mutableStateOf(store.invite) }
    LaunchedEffect(Unit) { checkInvite(ctx) { invited = store.invite } }
    // Sin el acceso al uso no hay nada después: las páginas que siguen aparecen recién al darlo.
    val pages by rememberUpdatedState(if (!access) NAME else if (invited == null) NAME + 1 else NAME + 2)
    val pager = rememberPagerState { pages }
    val scope = rememberCoroutineScope()
    var asked by remember { mutableStateOf(false) }
    var denied by remember { mutableStateOf(false) }
    val to: (Int) -> Unit = { scope.launch { pager.animateScrollToPage(it) } }

    // Volvió de Ajustes sin dar el acceso: avisar.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME && asked) denied = !hasUsageAccess(ctx)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    // Al volver de Ajustes con el acceso dado, sigue sola.
    LaunchedEffect(access) { if (access && pager.currentPage == PERMISSION) pager.animateScrollToPage(NAME) }
    BackHandler(pager.currentPage > 0) { to(pager.currentPage - 1) }

    val afterName: () -> Unit = { if (invited == null) onDone(0) else to(NAME + 1) }
    /** Entra al grupo con los puntos de hoy ya guardados: lo ganado antes de entrar no va al reparto. */
    val enterGroup: (Group) -> Unit = { g ->
        scope.launch {
            withContext(Dispatchers.Default) { sync(ctx) }
            joinGroup(store, g)
            store.invite = null
            onDone(1)
        }
    }
    val next: () -> Unit = {
        when (pager.currentPage) {
            0 -> to(PERMISSION)
            PERMISSION -> if (access) to(NAME) else {
                asked = true
                openUsageSettings(ctx)
            }
            NAME -> {
                cleanName(name).takeIf { it.isNotEmpty() }?.let { store.nickname = it }
                afterName()
            }
            else -> invited?.let { enterGroup(it.group) } ?: onDone(0)
        }
    }

    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
        Row(Modifier.fillMaxWidth().height(44.dp), verticalAlignment = Alignment.CenterVertically) {
            if (pager.currentPage > 0) Box(Modifier.offset(x = (-10).dp).size(44.dp).clip(CircleShape).clickable(role = Role.Button) { to(pager.currentPage - 1) },
                contentAlignment = Alignment.Center) { LineIcon(LineIcons.BACK, Sand, t("Volver", "Back")) }
            Spacer(Modifier.weight(1f))
            if (pager.currentPage == NAME) TextLink(t("Saltar", "Skip"), afterName)
        }
        HorizontalPager(pager, Modifier.weight(1f)) { page ->
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
                when (page) {
                    0 -> {
                        Text(buildAnnotatedString {
                            append("off")
                            withStyle(SpanStyle(color = Accent)) { append(".") }
                        }, color = Sand, fontSize = 128.sp, lineHeight = 128.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-7).sp,
                            modifier = Modifier.padding(top = 24.dp).semantics { contentDescription = "off." })
                        Text(t("La vida pasa off.", "Life happens off."), color = Sand, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Bold,
                            letterSpacing = (-1).sp, modifier = Modifier.padding(top = 20.dp, bottom = 28.dp))
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Idea(LineIcons.LOCK, t("Con el celu bloqueado, sumás puntos.", "With your phone locked, you earn points."))
                            Idea(LineIcons.TODAY, t("Cada día tenés una meta. Cumplirla arma tu racha.", "Every day has a goal. Hit it to build your streak."))
                            Idea(LineIcons.PEOPLE, t("Con amigos es mejor: se juntan, dejan el celu y gana el que aguanta.", "Better with friends: meet up, put your phones down, and whoever holds out wins."))
                        }
                    }
                    PERMISSION -> {
                        Headline(t("Para contar, necesitamos ver cuánto usás el celu.", "To keep count, we need to see how much you use your phone."), 30)
                        Column(Modifier.padding(top = 28.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(20.dp)) {
                            Sees(LineIcons.EYE, t("Lo que vemos", "What we see"), Sand, listOf(
                                t("Cuánto tiempo está bloqueado", "How long it's locked"), t("Minutos en redes", "Minutes on social media"),
                                t("Cuántas veces lo desbloqueás", "How many times you unlock it")))
                            Box(Modifier.padding(vertical = 16.dp).fillMaxWidth().height(1.dp).background(Line))
                            Sees(LineIcons.EYE_OFF, t("Lo que nunca vemos", "What we never see"), Muted, listOf(
                                t("Mensajes, fotos ni lo que hacés adentro de las apps", "Messages, photos or anything you do inside your apps")))
                        }
                        Text(t("Todo queda en tu celu. Sin cuenta y sin servidor.", "Everything stays on your phone. No account, no server."), color = Muted, fontSize = 15.sp,
                            lineHeight = 21.sp, modifier = Modifier.padding(top = 16.dp))
                        if (!access) Text(if (denied) t("Todavía no está activado. Buscá «off.» en la lista de Android y prendé el permiso.",
                                "It's not on yet. Find “off.” in Android's list and turn the permission on.")
                            else t("En la lista de Android, buscá «off.» y activalo.", "In Android's list, find “off.” and turn it on."),
                            color = if (denied) ErrFg else Sand, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 20.dp).fillMaxWidth()
                                .clip(RoundedCornerShape(16.dp)).background(if (denied) ErrBg else Track).padding(16.dp))
                    }
                    NAME -> {
                        Headline(t("¿Cómo te llamamos?", "What should we call you?"))
                        Text(t("Así te ven tus amigos cuando se juntan.", "That's how friends see you when you meet up."), color = Muted, fontSize = 16.sp,
                            lineHeight = 22.sp, modifier = Modifier.padding(top = 8.dp))
                        Text(t("Tu nombre", "Your name"), color = Muted, fontSize = 14.sp, modifier = Modifier.padding(top = 32.dp))
                        UnderlinedField(name, t("Tu nombre", "Your name")) { name = it }
                        Row(Modifier.padding(top = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            LineIcon(LineIcons.TODAY, Sand, "", 22.dp)
                            Text(t("Tu meta diaria la armamos con tu primera semana de uso. Después la podés cambiar.",
                                "We'll set your daily goal from your first week. You can change it later."), color = Muted, fontSize = 15.sp, lineHeight = 21.sp)
                        }
                    }
                    else -> invited?.let { inv ->
                        val g = inv.group.name
                        Headline(if (inv.host.isEmpty()) t("Te invitaron a «$g».", "You're invited to “$g”.")
                            else t("${inv.host} te invitó a «$g».", "${inv.host} invited you to “$g”."))
                        Spacer(Modifier.height(16.dp))
                        Para(t("Entrás al grupo y, la primera vez que se junten, escaneás el código de quien arranque.",
                            "Join the group. The first time you meet up, scan the code of whoever starts."))
                    }
                }
            }
        }
        Row(Modifier.padding(bottom = 20.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(if (invited == null) NAME + 1 else NAME + 2) { i ->
                val w by animateDpAsState(if (i == pager.currentPage) 24.dp else 6.dp, label = "dot")
                Box(Modifier.size(w, 6.dp).clip(CircleShape).background(if (i == pager.currentPage) Sand else Dim))
            }
        }
        PrimaryButton(when (pager.currentPage) {
            0 -> t("Empezar", "Start")
            PERMISSION -> if (access) t("Siguiente", "Next") else if (denied) t("Abrir Ajustes de nuevo", "Open Settings again") else t("Dar acceso", "Grant access")
            NAME -> t("Listo", "Done")
            else -> t("Entrar", "Let's go")
        }, onClick = next)
    }
}

/** Una idea en una línea, con su ícono. */
@Composable
private fun Idea(icon: LineIcons, text: String) = Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
    LineIcon(icon, Sand, "", 22.dp)
    Text(text, color = Sand, fontSize = 16.sp, lineHeight = 22.sp)
}

@Composable
private fun Sees(icon: LineIcons, title: String, color: Color, items: List<String>) = Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        LineIcon(icon, color, "", 18.dp)
        Text(title, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
    }
    items.forEach { Row(Modifier.padding(start = 26.dp)) {
        Text("·", color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(12.dp))
        Text(it, color = color, fontSize = 15.sp, lineHeight = 21.sp)
    } }
}

@Composable
private fun Headline(text: String, size: Int = 36) =
    Text(text, color = Sand, fontSize = size.sp, lineHeight = (size * 1.05).sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1).sp)

/** Campo de texto con una raya abajo, sin caja. */
@Composable
private fun UnderlinedField(value: String, label: String, onChange: (String) -> Unit) {
    val ink = Sand
    BasicTextField(
        value, { onChange(it.take(20)) },
        Modifier.padding(top = 6.dp).fillMaxWidth().semantics { contentDescription = label }
            .drawBehind { drawLine(ink, Offset(0f, size.height), Offset(size.width, size.height), 2.dp.toPx()) },
        textStyle = LocalTextStyle.current.merge(TextStyle(color = ink, fontSize = 28.sp, fontWeight = FontWeight.Medium)),
        singleLine = true,
        cursorBrush = SolidColor(Accent),
        decorationBox = { inner -> Box(Modifier.heightIn(min = 56.dp), contentAlignment = Alignment.CenterStart) { inner() } },
    )
}

@Composable
internal fun Revoked(onFix: () -> Unit) {
    Column(Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp)) {
        Spacer(Modifier.weight(1f))
        Headline(t("Perdimos el acceso al uso.", "We lost usage access."), 40)
        Spacer(Modifier.height(16.dp))
        Para(t("Sin ese permiso no sumamos puntos. Lo que ya ganaste queda guardado.",
            "Without it we can't count points. What you already earned is safe."))
        Spacer(Modifier.height(40.dp))
        PrimaryButton(t("Volver a dar acceso", "Grant access again"), onClick = onFix)
    }
}

/** Lo que Health Connect muestra al preguntar para qué queremos los datos. */
@Composable
internal fun HealthRationale() = Column(Modifier.fillMaxSize().background(Bg).safeDrawingPadding().padding(24.dp)) {
    Title(t("Para qué leemos tu actividad", "Why we read your activity"), 36)
    Para(t("Leemos tus pasos y tus sesiones de ejercicio para sumarte puntos: los pasos solo cuentan si diste con " +
        "el celu bloqueado, y el ejercicio cargado a mano no cuenta.",
        "We read your steps and workouts to give you points: steps only count while your phone is locked, " +
        "and workouts entered by hand don't count."))
    Spacer(Modifier.height(16.dp))
    Para(t("Todo queda en tu celu. Sin cuenta, sin servidor y sin publicidad. No escribimos nada en Health Connect.",
        "Everything stays on your phone. No account, no server, no ads. We never write to Health Connect."))
}
