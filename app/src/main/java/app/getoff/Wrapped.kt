package app.getoff

import androidx.activity.compose.BackHandler
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle

// «Tu año off»: el año en historias, un dato por pantalla, y al final la tarjeta para compartir.
// Todo sale de lo que ya está guardado en el celu.

/** Lo que cuentan las historias. Lo que no hay (sin pasos, sin switch offs) queda en 0 o null y esa pantalla no aparece. */
data class Wrapped(
    val year: Int,
    val since: LocalDate,
    val lockedMin: Int,
    val points: Int,
    val bestDay: Day?,
    /** El día de la semana que más se despega, con su promedio de minutos bloqueado. */
    val bestWeekday: Pair<DayOfWeek, Int>?,
    val bestStreak: Int,
    val goals: Int,
    val recoveredMin: Int,
    val steps: Int,
    val hangouts: Int,
    /** Con quién más se juntó y en cuántas. */
    val friend: Pair<String, Int>?,
    /** Switch offs en que fue quien más aguantó. */
    val stars: Int,
)

private fun Long.date() = Instant.ofEpochMilli(this).atZone(ZoneId.systemDefault()).toLocalDate()

/**
 * `days`: desde la instalación, del más viejo al más nuevo. `meetings`: los switch offs, y las juntadas de antes.
 * Null si ese año no hay ni un día.
 */
fun wrapped(days: List<Day>, frozen: Set<LocalDate>, irl: List<Entry>, meetings: List<SwitchOff>, me: String, year: Int): Wrapped? {
    val ys = days.filter { it.date.year == year }.ifEmpty { return null }
    val closed = ys.filter { it.closed }
    // El día de la semana: con dos semanas de datos como mínimo, y solo si se despega del promedio.
    val avg = closed.map { it.blocks }.average()
    // Se elige por bloques, que existen desde siempre: el tiempo real solo está en los días nuevos y los haría ganar.
    val weekday = closed.takeIf { it.size >= 14 }?.groupBy { it.date.dayOfWeek }
        ?.mapValues { (_, d) -> d.map { it.blocks }.average() }?.maxByOrNull { it.value }
        ?.takeIf { it.value > 0 && it.value >= avg * 1.2 }?.let { (day, _) -> day to closed.filter { it.date.dayOfWeek == day }.map { it.lockedMin }.average().toInt() }
    val mine = meetings.filter { it.to.date().year == year && it.players.any { m -> m.id == me } }
    val friend = mine.flatMap { f -> f.players.filter { it.id != me } }.groupBy { it.id }.maxByOrNull { it.value.size }
        ?.let { (_, seen) -> seen.last().name to seen.size }
    return Wrapped(
        year = year,
        since = ys.first().date,
        lockedMin = ys.sumOf { it.lockedMin },
        points = ys.sumOf { it.total } + irl.filter { it.date.year == year }.sumOf { it.amount },
        bestDay = ys.maxByOrNull { it.lockedMin }?.takeIf { it.lockedMin > 0 },
        bestWeekday = weekday,
        bestStreak = bestStreak(ys.map { it.met || it.date in frozen }),
        goals = ys.count { it.met },
        recoveredMin = recoveredMinutes(days.filter { it.date.year <= year }.map { it.socialMin }, ys.size),
        steps = ys.sumOf { it.steps },
        hangouts = mine.size,
        friend = friend,
        stars = mine.count { f -> f.players.size > 1 && f.result().first().let { it.id == me && it.points > 0 } },
    )
}

/** «Tu año off» de lo que muestra la app. */
fun Snapshot.wrapped(year: Int) = wrapped(days, frozen, rondaLedger, oldMeetings + irl.log, myId, year)

internal fun hoursText(min: Int) = if (min < 60) "$min min" else "${min / 60} h"

/** Las filas de la tarjeta y del resumen final. */
fun Wrapped.summary() = buildList {
    add(t("Puntos", "Points") to thousands(points))
    add(t("Metas cumplidas", "Goals met") to "$goals")
    if (bestStreak > 1) add(t("Mejor racha", "Best streak") to t("$bestStreak días", "$bestStreak days"))
    if (steps > 0) add(t("Pasos con el celu bloqueado", "Steps with my phone locked") to thousands(steps))
    if (hangouts > 0) add("Switch offs" to "$hangouts")
}.take(5)

/** Una pantalla: fondo y tinta, de qué habla, el número grande y una línea abajo. */
private class Slide(val bg: Color, val fg: Color, val kicker: String, val big: String, val sub: String)

private val Ink = Color(0xFF121212)
private val Paper = Color(0xFFF2F2EE)
private val Dark = Color(0xFF0B0B0B)

private fun weekday(d: DayOfWeek, plural: Boolean): String {
    val name = d.getDisplayName(TextStyle.FULL, loc).replaceFirstChar { it.uppercase() }
    return if (!plural) name else if (isEs) (if (name.endsWith("s")) name else name + "s") else name + "s"
}

private fun slides(w: Wrapped): List<Slide> = buildList {
    val since = w.since.label(t("d 'de' MMMM", "MMMM d"))
    add(Slide(Dark, Paper, t("Tu año en off.", "Your year in off."), t("Tu ${w.year} off.", "Your ${w.year} off."),
        t("Desde el $since. Mirá lo que hiciste.", "Since $since. Here's what you did.")))
    add(Slide(Accent, Ink, t("Con el celu bloqueado", "With your phone locked"), hoursText(w.lockedMin),
        (w.lockedMin / (24 * 60)).let { d -> if (d >= 1) t(if (d == 1) "Es un día entero." else "Son $d días enteros.", if (d == 1) "That's a whole day." else "That's $d whole days.")
            else t("Tiempo tuyo, no de la pantalla.", "Your time, not the screen's.") }))
    // Con un solo día, el mejor día es el total: no se repite.
    w.bestDay?.takeIf { it.lockedMin < w.lockedMin }?.let { d ->
        add(Slide(Dark, Paper, t("Tu mejor día", "Your best day"), hoursText(d.lockedMin),
            t("El ${d.date.label("EEEE d 'de' MMMM").lowercase(loc)}.", "${d.date.label("EEEE, MMMM d")}.")))
    }
    w.bestWeekday?.let { (day, min) ->
        add(Slide(Accent, Ink, t("Tu día más off", "Your most off day"), weekday(day, plural = true),
            t("${hoursText(min)} en promedio con el celu bloqueado.", "${hoursText(min)} on average with your phone locked.")))
    }
    if (w.bestStreak > 1) add(Slide(Dark, Paper, t("Tu mejor racha", "Your best streak"), t("${w.bestStreak} días", "${w.bestStreak} days"),
        t("Y ${w.goals} metas cumplidas en total.", "And ${w.goals} goals met in total.")))
    if (w.recoveredMin >= 30) add(Slide(Social, Ink, t("Redes", "Social media"), hoursText(w.recoveredMin),
        t("menos que tu promedio. Le ganaste al scroll.", "less than your average. You beat the scroll.")))
    if (w.steps >= 1_000) add(Slide(Move, Paper, t("Pasos con el celu bloqueado", "Steps with your phone locked"), thousands(w.steps),
        (w.steps * 0.75 / 1000).toInt().let { km -> if (km >= 1) t("Unos $km km sin mirar la pantalla.", "About $km km without looking at the screen.") else t("Sin mirar la pantalla.", "Without looking at the screen.") }))
    if (w.hangouts > 0) add(Slide(Dark, Paper, "IRL", if (w.hangouts == 1) "1 switch off" else "${w.hangouts} switch offs",
        listOfNotNull(
            w.friend?.let { (name, n) -> t("Con $name, en ${if (n == 1) "una" else "$n"}.", "With $name, in ${if (n == 1) "one" else "$n"}.") },
            w.stars.takeIf { it > 0 }?.let { t(if (it == 1) "Una vez aguantaste más que nadie." else "$it veces aguantaste más que nadie.", if (it == 1) "Once, you held out the longest." else "You held out the longest $it times.") },
        ).joinToString(" ").ifEmpty { t("Celus bloqueados, gente adelante.", "Phones locked, people in front of you.") }))
}

/** Cuánto dura cada pantalla antes de pasar sola. */
private const val SLIDE_MS = 5_000

/** Las historias de «Tu año off». Tocar a la derecha avanza y a la izquierda vuelve; la última es el resumen para compartir. */
@Composable
internal fun Stories(w: Wrapped, onShare: () -> Unit, onClose: () -> Unit) = Night {
    val list = remember(w) { slides(w) }
    val count = list.size + 1 // y el resumen
    var i by remember { mutableIntStateOf(0) }
    val last = i == list.size
    val progress = remember { Animatable(0f) }
    LaunchedEffect(i) {
        progress.snapTo(0f)
        if (last) return@LaunchedEffect
        progress.animateTo(1f, tween(SLIDE_MS, easing = LinearEasing))
        i++
    }
    BackHandler(onBack = onClose)
    val slide = list.getOrNull(i)
    val bg by animateColorAsState(slide?.bg ?: Dark, tween(300), label = "fondo")
    val fg = slide?.fg ?: Paper
    Box(Modifier.fillMaxSize().background(bg)
        .pointerInput(Unit) { detectTapGestures { o -> if (o.x < size.width / 3) { if (i > 0) i-- } else if (i < list.size) i++ } }
        .semantics { onClick(t("Siguiente", "Next")) { if (i < list.size) i++; true } }) {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            Row(Modifier.padding(top = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                repeat(count) { k ->
                    Box(Modifier.weight(1f).height(3.dp).clip(CircleShape).background(fg.copy(alpha = 0.3f))) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(if (k < i) 1f else if (k == i) progress.value else 0f).background(fg))
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                OffMark(20.sp, fg, dot = if (bg == Accent) fg else Accent)
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClose), contentAlignment = Alignment.Center) {
                    LineIcon(LineIcons.CLOSE, fg, t("Cerrar", "Close"), 22.dp)
                }
            }
            Spacer(Modifier.weight(1f))
            if (slide != null) {
                Text(slide.kicker, color = fg.copy(alpha = 0.75f), fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium)
                Text(slide.big, color = fg, fontSize = if (slide.big.length > 7) 64.sp else 96.sp, lineHeight = if (slide.big.length > 7) 70.sp else 100.sp,
                    fontWeight = FontWeight.ExtraBold, letterSpacing = (-3).sp, modifier = Modifier.padding(vertical = 8.dp))
                Text(slide.sub, color = fg, fontSize = 22.sp, lineHeight = 30.sp, fontWeight = FontWeight.Medium)
                Spacer(Modifier.weight(0.6f))
            } else {
                Text(t("Tu ${w.year} off", "Your ${w.year} off"), color = Paper.copy(alpha = 0.75f), fontSize = 20.sp)
                Text(hoursText(w.lockedMin), color = Paper, fontSize = 96.sp, lineHeight = 100.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-3).sp)
                Text(t("con el celu bloqueado", "with your phone locked"), color = Paper, fontSize = 20.sp, modifier = Modifier.padding(bottom = 24.dp))
                w.summary().forEach { (k, v) ->
                    Box(Modifier.fillMaxWidth().height(1.dp).background(Paper.copy(alpha = 0.2f)))
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(k, color = Paper, fontSize = 17.sp, modifier = Modifier.weight(1f))
                        Text(v, color = Paper, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.weight(1f))
                Row(Modifier.padding(bottom = 24.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Box(Modifier.weight(1f)) { OutlineButton(t("Listo", "Done"), onClose) }
                    Box(Modifier.weight(1f)) { PrimaryButton(t("Compartir", "Share"), color = Accent, onClick = onShare) }
                }
            }
        }
    }
}
