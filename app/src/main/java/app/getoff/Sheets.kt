package app.getoff

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.produceState
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationManagerCompat
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import java.time.LocalDate

/** Qué hoja está abierta sobre la pantalla. */
sealed interface Sheet {
    data class Family(val kind: Kind) : Sheet
    data object Goal : Sheet
    data object Level : Sheet
    data object Streak : Sheet
    data object Settings : Sheet
    data object Rules : Sheet
    data object RondaRules : Sheet
    data class Meeting(val f: Final) : Sheet
    data class Day(val date: LocalDate) : Sheet
    data class ShareWeek(val monday: LocalDate) : Sheet
    /** «Tu año off»: no es una hoja, ocupa toda la pantalla. */
    data class Wrapped(val year: Int) : Sheet
}

enum class Kind { LOCKED, MOVE, SOCIAL }

@Composable
fun SheetContent(sheet: Sheet, s: Snapshot, open: (Sheet?) -> Unit, onChanged: () -> Unit) =
    Column(Modifier.verticalScroll(rememberScrollState()).padding(start = 24.dp, end = 24.dp, bottom = 32.dp)) {
        when (sheet) {
            is Sheet.Family -> FamilySheet(sheet.kind, s) { onChanged(); open(null) }
            Sheet.Goal -> GoalSheet(s) { onChanged(); open(null) }
            Sheet.Level -> LevelSheet(s)
            Sheet.Streak -> StreakSheet(s)
            Sheet.Settings -> SettingsSheet(s, open, onChanged)
            Sheet.Rules -> { SheetTitle(t("Cómo se suma", "How points work")); RulesList() }
            Sheet.RondaRules -> RondaRulesSheet()
            is Sheet.Meeting -> MeetingSheet(sheet.f, s.myId)
            is Sheet.Day -> DaySheet(sheet.date, s)
            is Sheet.ShareWeek -> ShareWeekSheet(s, sheet.monday)
            is Sheet.Wrapped -> {}
        }
    }

/** Elegir con qué diseño compartir la semana. Cada semana arranca en otro, para no compartir siempre lo mismo. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ShareWeekSheet(s: Snapshot, monday: LocalDate) {
    val ctx = LocalContext.current
    val w = remember(s, monday) { weekStats(s, monday) }
    val styles = CardStyle.entries
    val pager = rememberPagerState(initialPage = w.weekNumber % styles.size) { styles.size }
    SheetTitle(t("Compartir la semana", "Share the week"))
    HorizontalPager(pager, Modifier.fillMaxWidth(), contentPadding = PaddingValues(horizontal = 40.dp), pageSpacing = 12.dp) { i ->
        val preview by produceState<ImageBitmap?>(null, w, i) {
            value = withContext(Dispatchers.Default) { renderWeek(ctx, styles[i], w, 0.5f).asImageBitmap() }
        }
        Box(Modifier.fillMaxWidth().aspectRatio(9f / 16f).clip(RoundedCornerShape(16.dp)).background(Track)) {
            preview?.let { Image(it, contentDescription = styles[i].label, modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f)) }
        }
    }
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(styles[pager.currentPage].label, color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(styles.size) { i ->
                Box(Modifier.size(if (i == pager.currentPage) 18.dp else 6.dp, 6.dp).clip(CircleShape)
                    .background(if (i == pager.currentPage) Sand else Dim))
            }
        }
    }
    Spacer(Modifier.height(20.dp))
    PrimaryButton(t("Compartir", "Share")) { shareBitmap(ctx, renderWeek(ctx, styles[pager.currentPage], w)) }
}

@Composable
private fun SheetTitle(text: String) =
    Text(text, color = Sand, fontSize = 28.sp, fontWeight = FontWeight.Bold, lineHeight = 32.sp, letterSpacing = (-0.8).sp,
        modifier = Modifier.padding(top = 8.dp, bottom = 16.dp))

@Composable
private fun Big(value: String, hint: String, color: Color = Sand) =
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(value, color = color, fontSize = 80.sp, fontWeight = FontWeight.SemiBold, lineHeight = 84.sp, letterSpacing = (-3).sp)
        Text(hint, color = Muted, fontSize = 17.sp, modifier = Modifier.padding(bottom = 14.dp))
    }

@Composable
private fun Kicker(text: String) = Text(text, color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))

@Composable
private fun Label(text: String) = Text(text, color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 24.dp, bottom = 8.dp))

@Composable
private fun Note(text: String, top: Int = 20) = Text(text, color = Muted, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = top.dp))

@Composable
private fun Hairline() = Box(Modifier.fillMaxWidth().height(1.dp).background(Line))

/** Fila sin punto, con el valor en el color que haga falta. */
@Composable
private fun Item(label: String, value: String, color: Color = Muted, bold: Boolean = false, last: Boolean = false, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(label, color = Sand, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, color = color, fontSize = 15.sp, fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal)
        if (onClick != null) Text("›", color = Faint, fontSize = 16.sp)
    }
    if (!last) Hairline()
}

@Composable
internal fun ThinBar(fraction: Float, color: Color, marker: Float? = null) =
    Box(Modifier.fillMaxWidth().height(18.dp), contentAlignment = Alignment.CenterStart) {
        Box(Modifier.fillMaxWidth().height(6.dp).clip(CircleShape).background(Track2)) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(6.dp).clip(CircleShape).background(color))
        }
        marker?.let { m -> Box(Modifier.fillMaxWidth(m.coerceIn(0f, 1f))) { Box(Modifier.align(Alignment.CenterEnd).size(2.dp, 18.dp).background(Sand)) } }
    }

/** Conectar Health Connect: pedir permiso si está, o mandar a instalarlo. */
internal fun connectHealth(ctx: android.content.Context, health: Health, ask: ActivityResultLauncher<Set<String>>) {
    if (health == Health.ASK) ask.launch(healthRequest(ctx))
    else runCatching {
        ctx.startActivity(Intent(Intent.ACTION_VIEW,
            Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding")))
    }
}

// ---------- Familias ----------

@Composable
private fun FamilySheet(kind: Kind, s: Snapshot, onDone: () -> Unit) {
    val d = s.today
    val (color, title, points) = when (kind) {
        Kind.LOCKED -> Triple(Accent, t("Celu bloqueado", "Phone locked"), d.lockedPoints)
        Kind.MOVE -> Triple(Move, t("Movimiento", "Movement"), d.movePoints)
        Kind.SOCIAL -> Triple(Social, t("Redes y desbloqueos", "Social & unlocks"), d.socialPoints)
    }
    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(title, color = Muted, fontSize = 15.sp)
    }
    Row(Modifier.padding(top = 6.dp, bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(points(points), color = Sand, fontSize = 72.sp, lineHeight = 72.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-3).sp, modifier = Modifier.alignByBaseline())
        Text(t("hoy", "today"), color = Muted, fontSize = 18.sp, modifier = Modifier.alignByBaseline())
    }
    when (kind) {
        Kind.LOCKED -> LockedDetail(s, onDone)
        Kind.MOVE -> MoveDetail(s)
        Kind.SOCIAL -> SocialDetail(s)
    }
}

/** De dónde salen los puntos: qué es, cuánto va hoy, su regla en una línea y lo que suma. */
@Composable
private fun RuleRow(title: String, now: String, rule: String, points: Int) {
    Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(buildAnnotatedString {
                append(title)
                withStyle(SpanStyle(color = Muted, fontWeight = FontWeight.Normal)) { append(" · $now") }
            }, color = Sand, fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold)
            Text(rule, color = Muted, fontSize = 14.sp, lineHeight = 19.sp)
        }
        Text(points(points), color = if (points == 0) Muted else Sand, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
    Hairline()
}

@Composable
private fun LockedDetail(s: Snapshot, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val d = s.today
    Hairline()
    RuleRow(t("Bloqueado", "Locked"), if (d.blocks > 0) duration(d.blocks * 30) else t("todavía nada", "nothing yet"), t("1 punto cada 30 min, de 8 a 24 h", "1 point every 30 min, 8 am to midnight"), d.blocks)
    RuleRow(t("Descanso largo", "Long rest"), if (d.restBonus > 0) t("2 h seguidas", "2 h straight") else t("ninguno hoy", "none today"), t("1 más cada 2 h sin desbloquear", "1 more every 2 h without unlocking"), d.restBonus)
    RuleRow(t("Sesiones", "Sessions"), if (d.sessionBonus > 0) t("bloques ×2", "blocks ×2") else t("ninguna hoy", "none today"), t("Los bloques de una sesión valen doble", "Blocks in a session count double"), d.sessionBonus)
    s.session?.let { (start, minutes) ->
        Note(t("Sesión en curso · termina ${clock(start + minutes * 60_000L)}", "Session in progress · ends ${clock(start + minutes * 60_000L)}"), top = 24)
        return
    }
    var picked by remember { mutableIntStateOf(60) }
    Text(t("Empezar una sesión", "Start a session"), color = Sand, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 24.dp))
    Row(Modifier.padding(top = 12.dp, bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SESSION_OPTIONS.forEach { min ->
            Column(
                Modifier.weight(1f).height(64.dp).clip(RoundedCornerShape(16.dp)).background(Card)
                    .border(if (min == picked) 2.dp else 1.dp, if (min == picked) Sand else Line, RoundedCornerShape(16.dp))
                    .selectable(selected = min == picked, role = Role.RadioButton) { picked = min },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                Text(duration(min), color = Sand, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                Text("+${sessionTotal(min)}", color = Muted, fontSize = 13.sp)
            }
        }
    }
    val end = clock(System.currentTimeMillis() + picked * 60_000L)
    val askNotifs = askNotifications()
    PrimaryButton(t("Empezar · termina $end", "Start · ends $end")) {
        startSession(ctx, picked)
        askNotifs()
        onDone()
    }
}

@Composable
private fun MoveDetail(s: Snapshot) {
    val ctx = LocalContext.current
    val d = s.today
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {}
    if (s.health != Health.ON) {
        Text(t("Sumá tus pasos y tu ejercicio desde Health Connect. Nada sale de tu celu y no escribimos nada ahí.", "Earn points for steps and exercise from Health Connect. Nothing leaves your phone and we never write there."),
            color = Sand, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(bottom = 24.dp))
        PrimaryButton(t("Conectar", "Connect")) { connectHealth(ctx, s.health, ask) }
        return
    }
    Hairline()
    RuleRow(t("Pasos", "Steps"), t("${thousands(d.steps)} con el celu bloqueado", "${thousands(d.steps)} with your phone locked"),
        t("1 punto cada 1.000 pasos. Los que das mirando el celu no cuentan.", "1 point every 1,000 steps. Steps taken while on your phone don't count."), d.stepBonus)
    RuleRow(t("Ejercicio", "Exercise"), if (d.exerciseMin > 0) duration(d.exerciseMin) else t("nada hoy", "nothing today"),
        t("1 punto cada 10 min de bici, gimnasio o natación.", "1 point every 10 min of cycling, gym or swimming."), d.exerciseBonus)
    d.exerciseByType.entries.sortedByDescending { it.value }.forEach { (type, min) -> Source(Move, exerciseName(type), "", duration(min)) }
    Note(t("Lo leemos de Health Connect. El ejercicio cargado a mano no cuenta. Pasados 10.000 pasos o 60 min, suma la mitad.", "Read from Health Connect. Exercise entered by hand doesn't count. Past 10,000 steps or 60 min, it earns half."))
}

/** Lo de hoy contra el promedio: la barra es hoy y la raya, el promedio. */
@Composable
private fun AgainstAverage(title: String, points: String, sub: String, today: Int, avg: Int?, faint: Boolean) {
    Row(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        Text(title, color = Sand, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(points, color = if (faint) Muted else Sand, fontSize = 16.sp, fontWeight = FontWeight.Bold)
    }
    Text(sub, color = Muted, fontSize = 14.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 4.dp, bottom = 6.dp))
    val scale = maxOf(avg ?: 0, today, 1) * if (avg != null && today > avg) 1f else 1.25f
    ThinBar(today / scale, Social, avg?.let { it / scale })
    Spacer(Modifier.height(16.dp))
}

@Composable
private fun SocialDetail(s: Snapshot) {
    val d = s.today
    val learning = t("Aprendiendo tu promedio · día ${s.historyCount + 1} de $HISTORY_DAYS", "Learning your average · day ${s.historyCount + 1} of $HISTORY_DAYS")
    val over = s.socialAvg?.let { d.socialMin - it }
    AgainstAverage(t("Redes · ${duration(d.socialMin)}", "Social media · ${duration(d.socialMin)}"), points(-d.socialPenalty), when {
        over == null -> learning
        over > 0 -> t("${duration(over)} más que tu promedio. Cada 5 min de más resta 1.", "${duration(over)} over your average. Every 5 min over takes 1 off.")
        else -> t("Te quedan ${duration(-over)} hasta tu promedio. Después, cada 5 min resta 1.", "${duration(-over)} left until your average. After that, every 5 min takes 1 off.")
    }, d.socialMin, s.socialAvg, faint = d.socialPenalty == 0)
    val avg = s.unlockHistory.takeIf { it.size >= HISTORY_DAYS }?.average()?.toInt()
    val less = avg?.let { it - d.unlocks }
    AgainstAverage(t("Desbloqueos · ${d.unlocks}", "Unlocks · ${d.unlocks}"), signed(unlockPoints(d.unlocks, s.unlockHistory)), when {
        less == null -> learning
        less > 0 -> t("$less menos que tu promedio. Se suma a la noche.", "$less under your average. Added tonight.")
        else -> t("${-less} más que tu promedio. Esta noche no suma.", "${-less} over your average. Nothing to add tonight.")
    }, d.unlocks, avg, faint = true) // a la noche: todavía no está en el total
    if (s.groups.isNotEmpty() && d.socialPenalty > 0) {
        val names = s.groups.map { it.name }.let { if (it.size == 1) it[0] else it.dropLast(1).joinToString(", ") + t(" y ", " and ") + it.last() }
        Text(if (s.groups.size == 1) t("Van ${d.socialPenalty} al pozo de $names. Se reparte en la próxima juntada.", "${d.socialPenalty} go into the $names pot. It's split at the next hangout.")
            else t("Van ${d.socialPenalty} al pozo de cada grupo: $names. Cada pozo se reparte en su próxima juntada.", "${d.socialPenalty} go into each group's pot: $names. Each pot is split at its next hangout."),
            color = Sand, fontSize = 15.sp, lineHeight = 21.sp,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(16.dp))
    }
}

// ---------- Meta ----------

@Composable
private fun GoalSheet(s: Snapshot, onSaved: () -> Unit) {
    val ctx = LocalContext.current
    val d = s.today
    var goal by remember { mutableIntStateOf(s.nextGoal) }
    val done = d.toGoal.coerceIn(0, d.goal)
    Kicker(t("Meta de hoy", "Today's goal"))
    Big("${d.toGoal.coerceAtLeast(0)}", if (d.met) t("de ${d.goal} · cumplida", "of ${d.goal} · met") else t("de ${d.goal} · faltan ${(d.goal - d.toGoal).coerceAtLeast(1)}", "of ${d.goal} · ${(d.goal - d.toGoal).coerceAtLeast(1)} to go"))
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(d.goal) { i -> Box(Modifier.weight(1f).height(20.dp).clip(RoundedCornerShape(6.dp)).background(if (i < done) Accent else Line)) }
    }
    Spacer(Modifier.height(24.dp))
    val prev = if (d.met) s.streak - 1 else s.streak
    Hairline()
    if (d.met) Item(t("Ganaste", "You earned"), t("+${d.goalBonus} y un día de racha", "+${d.goalBonus} and a streak day"), Accent, bold = true)
    else Item(t("Al cumplirla", "When you hit it"), t("+${goalBonus(d.goal, prev)} y un día de racha", "+${goalBonus(d.goal, prev)} and a streak day"), Accent, bold = true)
    Item(t("Tu racha lo multiplica", "Your streak multiplies it"), times(streakMultiplier(prev)), Sand, bold = true)
    Label(t("Meta diaria", "Daily goal"))
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        RoundButton("−", t("Menos tiempo", "Less time")) { goal = (goal - 1).coerceIn(GOAL_MIN, GOAL_MAX) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(hours(goal), color = Sand, fontSize = 40.sp, fontWeight = FontWeight.SemiBold, lineHeight = 44.sp, maxLines = 1)
            Text(t("bloqueado · $goal puntos por día", "locked · $goal points a day"), color = Muted, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
        RoundButton("+", t("Más tiempo", "More time")) { goal = (goal + 1).coerceIn(GOAL_MIN, GOAL_MAX) }
    }
    Text(
        if (goal != d.goal) t("Hoy seguís con ${hours(d.goal)}. La nueva arranca mañana.", "Today stays at ${hours(d.goal)}. The new one starts tomorrow.") else t("Un cambio arranca al día siguiente.", "Changes start the next day."),
        color = if (goal != d.goal) ErrFg else Faint, fontSize = 13.sp, textAlign = TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    )
    Spacer(Modifier.height(16.dp))
    PrimaryButton(t("Guardar", "Save"), enabled = goal != s.nextGoal) {
        Store(ctx).setGoal(goal, d.date)
        onSaved()
    }
}

// ---------- Nivel ----------

@Composable
private fun LevelSheet(s: Snapshot) {
    val max = s.level == LEVEL_MAX
    Kicker(t("${thousands(s.totalPoints)} puntos en total", "${thousands(s.totalPoints)} points in total"))
    Text(t("Nivel ${s.level}", "Level ${s.level}"), color = Sand, fontSize = 72.sp, fontWeight = FontWeight.ExtraBold, lineHeight = 76.sp, letterSpacing = (-3.5).sp)
    Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(10.dp).clip(CircleShape).background(Track)) {
        Box(Modifier.fillMaxWidth(s.levelProgress).height(10.dp).clip(CircleShape).background(Sand))
    }
    Text(if (max) AnnotatedString(t("Nivel máximo", "Top level")) else buildAnnotatedString {
        append(t("Faltan ", ""))
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(thousands(s.toNextLevel)) }
        append(t(" para el nivel ${s.level + 1}.", " to level ${s.level + 1}."))
        // El ritmo de los últimos 7 días, hoy incluido.
        val from = s.today.date.minusDays(6)
        val week = s.days.filter { !it.date.isBefore(from) }.sumOf { it.total } + s.rondaLedger.filter { !it.date.isBefore(from) }.sumOf { it.amount }
        weeksToLevel(s.toNextLevel, week)?.let {
            append(if (it == 1) t(" A tu ritmo, menos de una semana.", " At your pace, less than a week.") else t(" A tu ritmo, unas $it semanas.", " At your pace, about $it weeks."))
        }
    }, color = Sand, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 10.dp, bottom = 20.dp))
    (LEVEL_MAX downTo 1).forEach { n ->
        val current = n == s.level
        Hairline()
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.size(32.dp).clip(CircleShape).background(if (n < s.level) Sand else if (current) Accent else Track), contentAlignment = Alignment.Center) {
                Text("$n", color = if (n < s.level) Bg else if (current) Color(0xFF121212) else Muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            Text(t("Nivel $n", "Level $n"), color = if (n <= s.level) Sand else Muted, fontSize = 16.sp,
                fontWeight = if (current) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(thousands(levelStart(n)), color = Muted, fontSize = 15.sp)
        }
    }
    Hairline()
    Note(t("Tu nivel nunca baja, aunque pierdas puntos en una juntada.", "Your level never drops, even if you lose points at a hangout."))
}

// ---------- Racha ----------

@Composable
private fun StreakSheet(s: Snapshot) {
    val today = s.today.date
    Kicker(t("Racha · mejor ${s.bestStreak}", "Streak · best ${s.bestStreak}"))
    Big("${s.streak}", if (s.streak == 1) t("día", "day") else t("días", "days"), Accent)
    val byDate = s.days.associateBy { it.date }
    val days = (27 downTo 0).map { today.minusDays(it.toLong()) }
    Column(Modifier.padding(top = 24.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        days.chunked(7).forEach { week ->
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                week.forEach { date ->
                    val shape = RoundedCornerShape(10.dp)
                    Box(Modifier.weight(1f).aspectRatio(1f).clip(shape)
                        .background(when {
                            byDate[date]?.met == true -> Accent
                            date in s.frozen -> Shield
                            date == today -> SheetBg
                            else -> Track
                        })
                        .then(if (date == today) Modifier.border(2.dp, Sand, shape) else Modifier))
                }
            }
        }
    }
    Row(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
        listOf(Accent to t("meta", "goal"), Shield to t("comodín", "free pass")).forEach { (c, t) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(c))
                Text(t, color = Muted, fontSize = 13.sp)
            }
        }
    }
    Note(t("Un comodín por semana salva el primer día sin meta. ", "One free pass a week saves the first day you miss your goal. ") + if (s.freezeLeft) t("Esta semana lo tenés.", "You have it this week.") else t("Esta semana ya lo usaste.", "You already used it this week."), top = 16)
}

// ---------- Día ----------

@Composable
private fun DaySheet(date: LocalDate, s: Snapshot) {
    val d = s.days.firstOrNull { it.date == date }
    val ronda = s.rondaLedger.filter { it.date == date }
    val today = date == s.today.date
    val state = when {
        d?.met == true -> t("meta cumplida", "goal met")
        date in s.frozen -> t("comodín", "free pass")
        today -> t("en curso", "in progress")
        else -> t("sin meta", "no goal")
    }
    Kicker((if (today) t("Hoy", "Today") else date.label("EEEE d")) + " · " + state)
    Big(signed((d?.total ?: 0) + ronda.sumOf { it.amount }), t("puntos", "points"))
    Spacer(Modifier.height(20.dp))
    if (d == null && ronda.isEmpty()) { Note(t("Sin datos de ese día.", "No data for that day."), top = 0); return }
    val rows = buildList<@Composable () -> Unit> {
        if (d != null) {
            add { Source(Accent, t("Bloqueado", "Locked"), duration(d.blocks * 30), "+${d.blocks}") }
            if (d.restBonus > 0) add { Source(Accent, t("Descanso largo", "Long rest"), t("2 h seguidas", "2 h straight"), "+${d.restBonus}") }
            if (d.sessionBonus > 0) add { Source(Accent, t("Sesiones", "Sessions"), t("bloques ×2", "blocks ×2"), "+${d.sessionBonus}") }
            if (d.stepBonus > 0) add { Source(Move, t("Pasos", "Steps"), thousands(d.steps), "+${d.stepBonus}") }
            if (d.exerciseBonus > 0) add { Source(Move, t("Ejercicio", "Exercise"), duration(d.exerciseMin), "+${d.exerciseBonus}") }
            if (d.unlockBonus > 0) add { Source(Social, t("Desbloqueos", "Unlocks"), "${d.unlocks}", "+${d.unlockBonus}") }
            if (d.goalBonus > 0) add { Source(Accent, t("Meta", "Goal"), "bonus", "+${d.goalBonus}") }
            if (d.socialPenalty > 0) add { Source(Social, t("Redes", "Social media"), duration(d.socialMin), "−${d.socialPenalty}") }
        }
        ronda.forEach { e -> add { Source(Irl, t("IRL · ${e.label}", "IRL · ${e.label}"), "", signed(e.amount)) } }
    }
    Hairline()
    rows.forEach { it() }
}

// ---------- Ajustes ----------

private enum class Page { MAIN, NAME, PERMS, RULES }

@Composable
private fun SettingsSheet(s: Snapshot, open: (Sheet?) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    var page by remember { mutableStateOf(Page.MAIN) }
    // Se lee del sistema: getGrantedPermissions() de connect-client 1.1.0-alpha08 no lo incluía aunque estuviera dado.
    // Se recalcula en cada recarga (al volver de Health Connect la app se reanuda y recarga).
    val background = s.health == Health.ON && ctx.checkSelfPermission(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND) ==
        android.content.pm.PackageManager.PERMISSION_GRANTED
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {}
    // Con pasos y ejercicio ya dados, algunos Android no muestran el diálogo para el permiso de segundo plano:
    // si no vuelve concedido, abrimos la pantalla de permisos de Health Connect de la app.
    val askBackground = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) { granted ->
        if (HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND !in granted) openHealthPermissions(ctx)
    }
    val notifs = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
    // Acceso al uso siempre está: sin él no se llega acá.
    val total = if (s.health == Health.NONE) 2 else 3
    val granted = 1 + (if (notifs) 1 else 0) + (if (s.health == Health.ON) 1 else 0)

    if (page != Page.MAIN) Text(t("‹ Ajustes", "‹ Settings"), color = Muted, fontSize = 15.sp,
        modifier = Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { page = Page.MAIN }.padding(vertical = 12.dp))
    when (page) {
        Page.MAIN -> {
            SheetTitle(t("Ajustes", "Settings"))
            Rows {
                SettingRow(LineIcons.PERSON, t("Nombre", "Name"), s.nickname ?: t("elegir", "choose")) { page = Page.NAME }
                SettingRow(LineIcons.TARGET, t("Meta diaria", "Daily goal"), t("${s.nextGoal} puntos", "${s.nextGoal} points")) { open(Sheet.Goal) }
                SettingRow(LineIcons.BELL, t("Avisos", "Notifications"), if (notifs) t("activos", "on") else t("apagados", "off")) { openNotificationSettings(ctx) }
                SettingRow(LineIcons.SHIELD, t("Permisos", "Permissions"), t("$granted de $total", "$granted of $total"), last = true) { page = Page.PERMS }
            }
            Spacer(Modifier.height(12.dp))
            Rows { SettingRow(LineIcons.HELP, t("Cómo se suma", "How points work"), "", last = true) { page = Page.RULES } }
            val version = remember { runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull().orEmpty() }
            Text(t("Todo queda en tu celu. off. $version", "Everything stays on your phone. off. $version"), color = Faint, fontSize = 13.sp, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().padding(top = 20.dp))
        }
        Page.NAME -> {
            var name by remember { mutableStateOf(s.nickname.orEmpty()) }
            SheetTitle(t("Tu nombre", "Your name"))
            val ink = Sand
            BasicTextField(name, { name = it.take(20) }, singleLine = true, cursorBrush = SolidColor(Accent),
                textStyle = TextStyle(color = Sand, fontSize = 28.sp, fontWeight = FontWeight.Medium),
                modifier = Modifier.fillMaxWidth().height(56.dp).padding(top = 8.dp).drawBehind {
                    // Solo la línea de abajo, como en el diseño.
                    val w = 2.dp.toPx()
                    drawRect(ink, androidx.compose.ui.geometry.Offset(0f, size.height - w), androidx.compose.ui.geometry.Size(size.width, w))
                })
            Note(t("Lo ven tus grupos en el próximo encuentro.", "Your groups see it at the next meetup."), top = 12)
            Spacer(Modifier.height(24.dp))
            PrimaryButton(t("Guardar", "Save"), enabled = cleanName(name).isNotEmpty()) {
                Store(ctx).nickname = cleanName(name)
                onChanged()
                page = Page.MAIN
            }
        }
        Page.PERMS -> {
            SheetTitle(t("Permisos", "Permissions"))
            Hairline()
            Item(t("Acceso al uso", "Usage access"), t("activo", "on")) { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            Item(t("Notificaciones", "Notifications"), if (notifs) t("activas", "on") else t("apagadas", "off"), last = s.health == Health.NONE) {
                openNotificationSettings(ctx)
            }
            when (s.health) {
                Health.NONE -> Unit
                Health.ON -> {
                    Item(t("Pasos y ejercicio", "Steps and exercise"), t("activo", "on")) { openHealthPermissions(ctx) }
                    if (background) Item(t("Leer en segundo plano", "Read in the background"), t("activo", "on"), last = true)
                    else Item(t("Leer en segundo plano", "Read in the background"), t("activar", "turn on"), Accent, bold = true, last = true) {
                        askBackground.launch(setOf(HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND))
                    }
                }
                else -> Item(t("Pasos y ejercicio", "Steps and exercise"), t("conectar", "connect"), Accent, bold = true, last = true) { connectHealth(ctx, s.health, ask) }
            }
            Hairline()
            if (!notifs) Note(t("No te podemos avisar cuando cumplís la meta ni cuando llega el resumen del domingo.", "We can't tell you when you hit your goal or when the Sunday summary is ready."), top = 16)
        }
        Page.RULES -> { SheetTitle(t("Cómo se suma", "How points work")); RulesList() }
    }
}

private fun openNotificationSettings(ctx: android.content.Context) =
    ctx.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName))

/** Un grupo de filas en su tarjeta. */
@Composable
private fun Rows(content: @Composable () -> Unit) =
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(horizontal = 16.dp)) { content() }

@Composable
private fun SettingRow(icon: LineIcons, label: String, value: String, last: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        LineIcon(icon, Sand, "", 22.dp)
        Text(label, color = Sand, fontSize = 17.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        if (value.isNotEmpty()) Text(value, color = Muted, fontSize = 16.sp)
        LineIcon(LineIcons.NEXT, Muted, "", 18.dp)
    }
    if (!last) Hairline()
}

/** Todas las reglas, por familia: Ajustes y su hoja. */
@Composable
private fun RulesList() {
    Text(t("Tres cosas suman y una resta. Eso es todo.", "Three things add up and one takes away. That's it."), color = Muted, fontSize = 16.sp, lineHeight = 22.sp,
        modifier = Modifier.padding(bottom = 20.dp))
    RuleGroup(Accent, t("Celu bloqueado", "Phone locked"),
        t("Cada 30 min bloqueado (8 a 24 h)", "Every 30 min locked (8 am to midnight)") to "+1",
        t("Cada 2 h seguidas", "Every 2 h straight") to "+1",
        t("En una sesión, cada bloque", "In a session, each block") to "×2")
    RuleGroup(Move, t("Movimiento", "Movement"),
        t("Cada 1.000 pasos con el celu bloqueado", "Every 1,000 steps with your phone locked") to "+1",
        t("Cada 10 min de ejercicio", "Every 10 min of exercise") to "+1",
        note = t("Pasados 10.000 pasos o 60 min de ejercicio, suma la mitad.", "Past 10,000 steps or 60 min of exercise, it adds half."))
    RuleGroup(Social, t("Redes y desbloqueos", "Social & unlocks"),
        t("Cada 5 desbloqueos menos que tu promedio", "Every 5 unlocks under your average") to "+1",
        t("Cada $SOCIAL_MIN_PER_POINT min de redes sobre tu promedio", "Every $SOCIAL_MIN_PER_POINT min of social media over your average") to "−1",
        note = t("Las redes restan hasta $SOCIAL_PENALTY_CAP por día.", "Social media takes away up to $SOCIAL_PENALTY_CAP a day."))
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Card).padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(t("Meta del día", "Daily goal"), color = Sand, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(t("Cumplirla suma el 20 % de tu meta, hasta el doble con racha.", "Hitting it adds 20% of your goal, up to double with a streak."), color = Sand, fontSize = 15.sp, lineHeight = 21.sp)
        Text(t("Cada día de meta suma a tu racha. Si fallás un día, el comodín de la semana te la cuida.", "Every goal day adds to your streak. Miss one and your weekly free pass protects it."),
            color = Muted, fontSize = 14.sp, lineHeight = 20.sp)
    }
}

@Composable
private fun RuleGroup(color: Color, title: String, vararg rules: Pair<String, String>, note: String? = null) {
    Hairline()
    Row(Modifier.padding(vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(color))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = Sand, fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Bold)
            rules.forEach { (rule, value) ->
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(rule, color = Sand, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
                    Text(value, color = if (value.startsWith("−")) Muted else Sand, fontSize = 15.sp, lineHeight = 21.sp, fontWeight = FontWeight.Bold)
                }
            }
            note?.let { Text(it, color = Muted, fontSize = 14.sp, lineHeight = 19.sp) }
        }
    }
}

@Composable
internal fun NameField(name: String, label: String = t("¿Cómo te dicen?", "What should we call you?"), onChange: (String) -> Unit) =
    OutlinedTextField(name, { onChange(it.take(20)) }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true,
        colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Sand, unfocusedTextColor = Sand,
            focusedBorderColor = Accent, unfocusedBorderColor = Dim, focusedLabelColor = Accent, unfocusedLabelColor = Muted))

@Composable
internal fun Confirm(title: String, body: String, yes: String, onYes: () -> Unit, onNo: () -> Unit) = AlertDialog(
    onDismissRequest = onNo,
    containerColor = SheetBg,
    title = { Text(title, color = Sand) },
    text = { Text(body, color = Body) },
    confirmButton = { TextButton(onYes) { Text(yes, color = Sand, fontWeight = FontWeight.SemiBold) } },
    dismissButton = { TextButton(onNo) { Text(t("No", "No"), color = Muted) } },
)

// ---------- IRL ----------

@Composable
private fun RondaRulesSheet() {
    SheetTitle(t("Cómo funciona IRL", "How IRL works"))
    listOf(
        t("Si alguien se pasa de redes, esos puntos van al pozo de cada uno de sus grupos.", "Go over on social media and those points go into the pot of each of your groups."),
        t("El pozo se reparte solo en persona, entre los presentes, según lo que ganó cada uno.", "The pot is only split in person, among those present, by what each one earned."),
        t("En una juntada, cada 30 min con todos los celus bloqueados vale doble. Cada desbloqueo pone $UNLOCK_FINE en el pozo.", "At a hangout, every 30 min with every phone locked counts double. Every unlock puts $UNLOCK_FINE into the pot."),
        t("El QR se escanea una vez, para entrar al grupo. Después los celus cercanos se suman y se reparten solos. Si no conectan, queda el QR.",
            "You scan the QR once, to join the group. After that, nearby phones join and settle on their own. If they don't connect, use the QR."),
        t("Sin servidor: todo va de celu a celu.", "No server: everything goes phone to phone."),
    ).forEachIndexed { i, t ->
        Hairline()
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp)) {
            Text("${i + 1}", color = Accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.width(24.dp))
            Text(t, color = Sand, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.weight(1f))
        }
    }
    Hairline()
}

@Composable
private fun MeetingSheet(f: Final, me: String) {
    val at = java.time.Instant.ofEpochMilli(f.to).atZone(java.time.ZoneId.systemDefault())
    Text(at.toLocalDate().label("EEEE d MMM") + " · " + at.toLocalTime().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")),
        color = Muted, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
    val rows = outcome(f).sortedByDescending { it.delta }
    val mine = rows.firstOrNull { it.id == me }
    if (mine != null) Big(signed(mine.delta), t("para vos", "for you"), if (mine.delta > 0) Accent else Sand)
    if (f.from > 0) Text(t("Juntada de ${duration(((f.to - f.from) / 60_000).toInt())}", "${duration(((f.to - f.from) / 60_000).toInt())} hangout"), color = Muted, fontSize = 14.sp,
        modifier = Modifier.padding(top = 8.dp))
    Label(t("${rows.size} presentes", "${rows.size} present"))
    rows.forEachIndexed { i, o -> Source(null, o.name, why(o), signed(o.delta), last = i == rows.lastIndex) }
}

/** Las reglas de puntos para el onboarding. */
@Composable
internal fun androidx.compose.foundation.layout.ColumnScope.HowItWorks() {
    Rule(Accent, t("1 punto cada 30 min", "1 point every 30 min"), t("con el celu bloqueado, entre las 8 y las 24 h. Dormir no cuenta.", "with your phone locked, between 8 am and midnight. Sleeping doesn't count."))
    Rule(Accent, t("Descanso largo", "Long rest"), t("1 punto extra cada 2 h seguidas sin desbloquear.", "1 extra point every 2 h straight without unlocking."))
    Rule(Accent, t("Sesiones", "Sessions"), t("Elegí 30 min, 1 h o 2 h y bloqueá el celu. Si no lo desbloqueás hasta el final, los bloques valen doble.", "Pick 30 min, 1 h or 2 h and lock your phone. If you don't unlock until the end, the blocks count double."))
    Rule(Social, t("Menos desbloqueos", "Fewer unlocks"), t("1 punto cada 5 desbloqueos menos que tu promedio. Se suma al cerrar el día.", "1 point for every 5 unlocks under your average. Added when the day closes."))
    Rule(Move, t("Pasos desenchufados", "Unplugged steps"), t("1 punto cada 1.000 pasos con el celu bloqueado. Pasados los 10.000, cada 2.000.", "1 point every 1,000 steps with your phone locked. Past 10,000, every 2,000."))
    Rule(Move, t("Ejercicio", "Exercise"), t("Bici, gimnasio, natación: 1 punto cada 10 min la primera hora, después cada 20.", "Cycling, gym, swimming: 1 point every 10 min for the first hour, then every 20."))
    Rule(Social, t("Redes de más restan", "Extra social media costs you"), t("Hasta tu promedio semanal no pasa nada. Después, 1 punto menos cada 5 min.", "Up to your weekly average nothing happens. After that, 1 point off every 5 min."))
    Rule(Ember, t("Meta y racha", "Goal and streak"), t("Al cumplir tu meta sumás un bonus y un día de racha. La racha multiplica el bonus, hasta ×2. ", "Hit your goal for a bonus and a streak day. The streak multiplies the bonus, up to ×2. ") +
        t("Un comodín por semana salva el primer día sin meta.", "One free pass a week saves the first day you miss your goal."))
}

/** La pantalla de permisos de Health Connect para esta app; si no existe, la de Health Connect en general. */
private fun openHealthPermissions(ctx: android.content.Context) {
    val app = Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, ctx.packageName)
    runCatching { ctx.startActivity(app) }
        .recoverCatching { ctx.startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
}
