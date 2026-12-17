package app.getoff

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.health.connect.client.PermissionController
import java.time.LocalTime

@Composable
internal fun Today(s: Snapshot, open: (Sheet) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    // Al volver del diálogo de Health Connect la app se reanuda y recarga sola.
    val ask = rememberLauncherForActivityResult(PermissionController.createRequestPermissionResultContract()) {}
    val d = s.today
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Wordmark()
            Spacer(Modifier.weight(1f))
            Box(
                Modifier.size(44.dp).offset(x = 10.dp).clip(CircleShape).clickable(role = Role.Button) { open(Sheet.Settings) },
                contentAlignment = Alignment.Center,
            ) { LineIcon(LineIcons.GEAR, Sand, t("Ajustes", "Settings")) }
        }
        Hero(s, open, onChanged)
        if (s.goalAdjusted) Text(t("Ajustamos tu meta a ${d.goal} con tu primera semana.", "We set your goal to ${d.goal} based on your first week."),
            color = Muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(top = 14.dp))
        Week(s) { open(Sheet.Streak) }
        Box(Modifier.padding(top = 20.dp).fillMaxWidth().height(1.dp).background(Line))
        FamilyRow(Accent, t("Celu bloqueado", "Phone locked"), when {
            d.blocks == 0 && d.sessionBonus == 0 -> t("Todavía nada hoy", "Nothing yet today")
            d.restBonus > 0 -> t("${duration(d.blocks * 30)} · 2 h seguidas", "${duration(d.blocks * 30)} · 2 h straight")
            else -> duration(d.blocks * 30)
        }, d.lockedPoints) { open(Sheet.Family(Kind.LOCKED)) }
        val move = t("Movimiento", "Movement")
        when (s.health) {
            Health.ON -> FamilyRow(Move, move, t("${thousands(d.steps)} pasos", "${thousands(d.steps)} steps") + " · " +
                if (d.exerciseMin > 0) t("${duration(d.exerciseMin)} de ejercicio", "${duration(d.exerciseMin)} of exercise") else t("sin ejercicio", "no exercise"),
                d.movePoints) { open(Sheet.Family(Kind.MOVE)) }
            Health.NONE -> {}
            else -> FamilyRow(Move, move, t("Sumá tus pasos y tu ejercicio", "Add your steps and exercise"), 0,
                action = if (s.health == Health.INSTALL) t("Instalar", "Install") else t("Conectar", "Connect")) { connectHealth(ctx, s.health, ask) }
        }
        val left = s.socialAvg?.let { it - d.socialMin }
        FamilyRow(Social, t("Redes y desbloqueos", "Social & unlocks"), when {
            left == null -> t("Aprendiendo tu promedio · día ${s.historyCount + 1} de $HISTORY_DAYS", "Learning your average · day ${s.historyCount + 1} of $HISTORY_DAYS")
            left > 0 -> t("Te quedan ${duration(left)} de redes", "${duration(left)} of social media left")
            left == 0 -> t("Llegaste a tu promedio de redes", "You've hit your social media average")
            else -> t("${duration(-left)} de redes de más", "${duration(-left)} over on social media")
        }, d.socialPoints) { open(Sheet.Family(Kind.SOCIAL)) }
        Spacer(Modifier.height(28.dp))
    }
}

/** Un número manda: lo de hoy contra la meta, qué falta y una sola acción. */
@Composable
private fun Hero(s: Snapshot, open: (Sheet) -> Unit, onChanged: () -> Unit) {
    val ctx = LocalContext.current
    val d = s.today
    val shown by animateIntAsState(d.toGoal, tween(600), label = "hoy")
    val firstDay = s.days.none { it.date.isBefore(d.date) }
    val missing = d.goal - d.toGoal
    val sleeping = LocalTime.now().hour < WAKE_HOUR
    // Dos tarjetas que pasan solas cada 3 s y se deslizan: hoy contra la meta, y los puntos de siempre con el nivel.
    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    // Pasan solas hasta que tocás la píldora o deslizás: desde ahí manda quien mira.
    var manual by remember { mutableStateOf(false) }
    val dragged by pager.interactionSource.collectIsDraggedAsState()
    if (dragged) manual = true
    LaunchedEffect(pager.currentPage, pager.isScrollInProgress, manual) {
        if (manual || pager.isScrollInProgress) return@LaunchedEffect
        delay(3_000)
        pager.animateScrollToPage((pager.currentPage + 1) % 2)
    }
    @Composable
    fun Head(label: String, pill: String, other: Int) = Row(Modifier.fillMaxWidth().padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = Muted, fontSize = 15.sp, lineHeight = 20.sp, modifier = Modifier.weight(1f))
        Box(Modifier.heightIn(min = 44.dp).clickable(role = Role.Button) { manual = true; scope.launch { pager.animateScrollToPage(other) } }, contentAlignment = Alignment.Center) {
            Text(pill, color = Sand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clip(CircleShape).background(Track.copy(alpha = 0.6f)).padding(horizontal = 12.dp, vertical = 7.dp))
        }
    }
    HorizontalPager(pager, Modifier.fillMaxWidth(), beyondViewportPageCount = 1, verticalAlignment = Alignment.Top) { page ->
    if (page == 1) Column(Modifier.fillMaxWidth().clickable(onClickLabel = t("Ver nivel", "See level")) { open(Sheet.Level) }) {
        Head((s.nickname?.let { t("$it, tenés", "$it, you have") } ?: t("Tenés", "You have")),
            t("Hoy ${d.toGoal.coerceAtLeast(0)}/${d.goal}", "Today ${d.toGoal.coerceAtLeast(0)}/${d.goal}"), 0)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(thousands(s.totalPoints), color = Sand, fontSize = if (s.totalPoints >= 10_000) 88.sp else 112.sp, lineHeight = 104.sp,
                fontWeight = FontWeight.ExtraBold, letterSpacing = (-5.6).sp, modifier = Modifier.alignByBaseline())
            Text(t("puntos", "points"), color = Muted, fontSize = 24.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.alignByBaseline())
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.Bottom) {
            Text(t("Nivel ${s.level}", "Level ${s.level}"), color = Sand, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            if (s.toNextLevel > 0) Text(t("${thousands(s.toNextLevel)} para el nivel ${s.level + 1}", "${thousands(s.toNextLevel)} to level ${s.level + 1}"), color = Muted, fontSize = 14.sp)
        }
        Box(Modifier.fillMaxWidth().height(12.dp).clip(CircleShape).background(Track)) {
            Box(Modifier.fillMaxWidth(s.levelProgress).fillMaxHeight().clip(CircleShape).background(Accent))
        }
    } else
    Column(Modifier.fillMaxWidth().clickable(onClickLabel = t("Ver o cambiar la meta", "See or change the goal")) { open(Sheet.Goal) }) {
        Head(d.date.label("EEEE d") + " · " + when {
            d.met -> t("Meta cumplida", "Goal met")
            firstDay -> t("Tu primer día", "Your first day")
            else -> s.nickname?.let { t("Hola, $it", "Hi, $it") } ?: t("Hola", "Hi")
        }, t("Nivel ${s.level} · ${thousands(s.totalPoints)} pts", "Level ${s.level} · ${thousands(s.totalPoints)} pts"), 1)
        Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(points(shown).removePrefix("+"), color = Sand, fontSize = 112.sp, lineHeight = 104.sp,
                fontWeight = FontWeight.ExtraBold, letterSpacing = (-5.6).sp, modifier = Modifier.alignByBaseline())
            Text("/${d.goal}", color = Muted, fontSize = 32.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp, modifier = Modifier.alignByBaseline())
        }
        Segments(if (d.met) d.goal else shown, d.goal)
        Text(buildAnnotatedString {
            val bold = SpanStyle(fontWeight = FontWeight.SemiBold)
            when {
                d.met -> {
                    withStyle(bold) { append(t("+${d.goalBonus} de bonus", "+${d.goalBonus} bonus")) }
                    append(t(" y tu racha sube a ${days(s.streak)}. Lo que sumes ahora va de yapa.", " and your streak is now ${days(s.streak)}. Anything else today is extra."))
                }
                sleeping -> append(t("De 0 a 8 h no suma: es para dormir.", "Midnight to 8 am doesn't count: that's for sleeping."))
                firstDay && d.toGoal <= 0 -> append(t("Bloqueá el celu y mirá cómo suma.", "Lock your phone and watch it add up."))
                else -> {
                    append(t("Te faltan ", ""))
                    withStyle(bold) { append("$missing") }
                    append(t(". Con ${duration(missing * 30)} más de celu bloqueado llegás.", " to go. ${duration(missing * 30)} more with your phone locked gets you there."))
                }
            }
        }, color = Sand, fontSize = 16.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 14.dp))
    }
    }
    // Dónde estás: dos puntitos.
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally)) {
        repeat(2) { Box(Modifier.size(6.dp).clip(CircleShape).background(if (it == pager.currentPage) Sand else Track)) }
    }
    val askNotifs = askNotifications()
    if (d.met) {
        Spacer(Modifier.height(18.dp))
        OutlineButton(t("Compartir la semana", "Share your week")) { open(Sheet.ShareWeek(weekOf(d.date))) }
    } else if (!sleeping) {
        Spacer(Modifier.height(18.dp))
        val minutes = sessionFor(missing)
        PrimaryButton(t("Bloquear ${duration(minutes)} · vale doble", "Lock for ${duration(minutes)} · counts double")) {
            startSession(ctx, minutes)
            askNotifs()
            onChanged()
        }
    }
}

private fun days(n: Int) = t(if (n == 1) "1 día" else "$n días", if (n == 1) "1 day" else "$n days")

/** La semana de lunes a domingo: cumplida, salvada con comodín, perdida o por venir. Hoy se llena hacia la meta. */
@Composable
private fun Week(s: Snapshot, onClick: () -> Unit) {
    val today = s.today.date
    val monday = weekOf(today)
    val install = s.days.firstOrNull()?.date ?: today
    val byDate = s.days.associateBy { it.date }
    val fill by animateFloatAsState((s.today.toGoal.toFloat() / s.today.goal).coerceIn(0f, 1f), tween(600), label = "hoy")
    Column(Modifier.padding(top = 28.dp).fillMaxWidth().clickable(onClickLabel = t("Ver racha", "See streak"), onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(t("Esta semana", "This week"), color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(if (s.streak == 0) t("Racha: arranca hoy", "Streak: starts today") else t("Racha de ${days(s.streak)}", "${days(s.streak)} streak"), color = Muted, fontSize = 14.sp)
        }
        Row(Modifier.padding(top = 10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            t("LMMJVSD", "MTWTFSS").forEachIndexed { i, letter ->
                val date = monday.plusDays(i.toLong())
                val isToday = date == today
                val bg: Color = when {
                    date.isBefore(install) -> Line
                    !date.isBefore(today) -> Track
                    byDate[date]?.met == true -> Accent
                    date in s.frozen -> Shield
                    else -> Track
                }
                Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(10.dp)).background(bg), contentAlignment = Alignment.BottomCenter) {
                        if (isToday) Box(Modifier.fillMaxWidth().fillMaxHeight(fill).background(Accent))
                    }
                    Text("$letter", color = if (isToday) Accent else Muted, fontSize = 12.sp,
                        fontWeight = if (isToday) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
                }
            }
        }
    }
}
