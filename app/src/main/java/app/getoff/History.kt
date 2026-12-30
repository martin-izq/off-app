package app.getoff

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import kotlin.math.abs

// ---------- Historial ----------

/** Alto de las barras, de la más alta a la línea de cero. */
private const val BAR_DP = 134
/** En una semana con días negativos, de la más alta a la más baja: los dos lados comparten la escala. */
private const val BAR_BOTH_DP = 180
/** Lugar para el número, arriba de la barra (o abajo, si es negativa). */
private const val NUMBER_DP = 22

/** Una semana por vez. El tiempo manda: las horas con el celu bloqueado, y abajo los puntos de cada día. */
@Composable
internal fun History(s: Snapshot, show: (Sheet) -> Unit) = Column(
    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 24.dp),
) {
    val today = s.today.date
    val ctx = LocalContext.current
    val first = s.days.firstOrNull()?.date ?: today
    var monday by remember { mutableStateOf(historyWeek(today, first)) }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(t("Historial", "History"), color = Sand, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp, modifier = Modifier.weight(1f))
        if (s.days.isNotEmpty()) Row(
            Modifier.heightIn(min = 44.dp).clip(CircleShape).background(Track.copy(alpha = 0.6f)).clickable(role = Role.Button) { show(Sheet.ShareWeek(monday)) }
                .padding(start = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            LineIcon(LineIcons.SHARE, Sand, "", 18.dp)
            Text(t("Compartir semana", "Share week"), color = Sand, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    // En diciembre (y hasta el 15 de enero): el año entero, para compartir.
    wrappedYear(today)?.let { year ->
        Row(Modifier.padding(top = 16.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Sand)
            .clickable(role = Role.Button) { show(Sheet.Wrapped(year)) }.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically) {
            OffMark(20.sp, Bg)
            Text(t("Tu $year off ya está listo", "Your $year off is ready"), color = Bg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(start = 12.dp))
            LineIcon(LineIcons.NEXT, Bg, "", 18.dp)
        }
    }

    val thisWeek = weekOf(today)
    Row(Modifier.fillMaxWidth().padding(top = 20.dp), verticalAlignment = Alignment.CenterVertically) {
        Arrow(LineIcons.BACK, t("Semana anterior", "Previous week"), monday > weekOf(first), (-12).dp) { monday = monday.minusDays(7) }
        val range = "${monday.dayOfMonth}" + (if (monday.month == monday.plusDays(6).month) "" else " ${monday.label("MMM").lowercase(loc)}") +
            t(" al ", " to ") + monday.plusDays(6).label("d MMM").lowercase(loc)
        Text(when (monday) {
            thisWeek -> t("Esta semana · ", "This week · ")
            thisWeek.minusDays(7) -> t("Semana pasada · ", "Last week · ")
            else -> ""
        } + range, color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center, modifier = Modifier.weight(1f))
        Arrow(LineIcons.NEXT, t("Semana siguiente", "Next week"), monday < thisWeek, 12.dp) { monday = monday.plusDays(7) }
    }

    val w = remember(s, monday) { weekStats(s, monday) }
    Text(if (w.lockedMin in 1..59) "${w.lockedMin} min" else "${w.lockedMin / 60} h", color = Sand, fontSize = 88.sp, lineHeight = 92.sp, fontWeight = FontWeight.ExtraBold,
        letterSpacing = (-4.4).sp, maxLines = 1, modifier = Modifier.padding(top = 8.dp))
    Text(t("con el celu bloqueado", "with your phone locked"), color = Sand, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val passes = s.frozen.count { it in monday..monday.plusDays(6) }
    Text(listOfNotNull(
        t("${w.met} ${if (w.met == 1) "meta" else "metas"}", "${w.met} ${if (w.met == 1) "goal" else "goals"}") + if (passes > 0) t(" y un comodín", " and a free pass") else "",
        w.recoveredMin.takeIf { it > 0 }?.let { t("${duration(it)} menos de redes que tu promedio", "${duration(it)} less social media than your average") },
        t("${thousands(w.points)} puntos", "${thousands(w.points)} points"),
    ).joinToString(" · "), color = Muted, fontSize = 15.sp, lineHeight = 21.sp, modifier = Modifier.padding(top = 6.dp))

    val byDate = s.days.associateBy { it.date }
    val irl = s.rondaLedger.groupBy { it.date }.mapValues { (_, e) -> e.sumOf { it.amount } }
    val dates = (0L..6L).map(monday::plusDays)
    fun total(date: LocalDate) = (byDate[date]?.total ?: 0) + (irl[date] ?: 0)
    // La raya de la meta: la del último día con datos de la semana.
    val goal = dates.mapNotNull { byDate[it]?.goal }.lastOrNull() ?: s.today.goal
    val top = maxOf(dates.maxOf(::total), goal)
    val low = -minOf(dates.minOf(::total), 0) // cuánto baja el peor día; 0 si ninguno es negativo
    val perPoint = (if (low > 0) BAR_BOTH_DP else BAR_DP).toFloat() / (top + low)
    val up = perPoint * top
    val below = if (low > 0) perPoint * low + NUMBER_DP else 0f
    val ink = Sand
    val zero = Line
    Box(Modifier.padding(top = 24.dp)) {
        // Alto fijo: número, barras hacia arriba, barras hacia abajo con su número, y la letra (24). Así las rayas caen en su lugar.
        Row(Modifier.fillMaxWidth().height((NUMBER_DP + up + below + 24).dp).drawWithContent {
            val base = size.height - (24 + below).dp.toPx()
            if (low > 0) drawLine(zero, Offset(0f, base), Offset(size.width, base), 1.dp.toPx())
            drawContent()
            val y = base - (perPoint * goal).dp.toPx()
            drawLine(ink.copy(alpha = 0.5f), Offset(0f, y), Offset(size.width, y), 1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
        }, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            dates.forEachIndexed { i, date ->
                val n = total(date)
                val day = byDate[date]
                @Composable
                fun Number() = Text(if (day == null) "" else "$n".replace('-', '−'), color = Muted, fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.SemiBold)
                @Composable
                fun Bar() = Box(Modifier.fillMaxWidth().height((perPoint * abs(n)).coerceAtLeast(4f).dp).clip(RoundedCornerShape(8.dp))
                    .background(if (day?.met == true) Accent else if (day == null) Line else Dim))
                Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(8.dp))
                    .then(if (day == null) Modifier else Modifier.clickable(onClickLabel = t("Ver día", "See day")) { show(Sheet.Day(date)) }),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Column(Modifier.fillMaxWidth().height((NUMBER_DP + up).dp), Arrangement.spacedBy(6.dp, Alignment.Bottom), Alignment.CenterHorizontally) {
                        if (n >= 0) { Number(); Bar() }
                    }
                    if (low > 0) Column(Modifier.fillMaxWidth().height(below.dp), Arrangement.spacedBy(6.dp), Alignment.CenterHorizontally) {
                        if (n < 0) { Bar(); Number() }
                    }
                    Text("${t("LMMJVSD", "MTWTFSS")[i]}", color = if (date == today) Accent else Muted, fontSize = 12.sp, lineHeight = 16.sp,
                        fontWeight = if (date == today) FontWeight.Bold else FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
    Text(t("- - tu meta: $goal", "- - your goal: $goal"), color = Muted, fontSize = 12.sp, modifier = Modifier.align(Alignment.End).padding(top = 6.dp))

    if (s.days.none { it.date != today }) Text(t("Tu historial arranca hoy. Cada día aparece acá con lo que sumó.", "Your history starts today. Each day shows up here with what it added."),
        color = Muted, fontSize = 15.sp, lineHeight = 22.sp, modifier = Modifier.padding(top = 16.dp))

    // Los días, del más nuevo al más viejo. Tocar uno abre su detalle.
    Box(Modifier.padding(top = 16.dp).fillMaxWidth().height(1.dp).background(Line))
    dates.reversed().mapNotNull { byDate[it] }.forEach { d ->
        val hint = when {
            d.met -> t("meta", "goal")
            d.date in s.frozen -> t("comodín", "free pass")
            d.date == today -> t("en curso", "in progress")
            else -> t("sin meta", "no goal")
        } + if (d.date in irl) " · switch off" else ""
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { show(Sheet.Day(d.date)) },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(16.dp)) { if (d.met) LineIcon(LineIcons.CHECK, Accent, "", 16.dp) }
            Text(if (d.date == today) t("Hoy", "Today") else d.date.label("EEEE d"), color = Sand, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(hint, color = Muted, fontSize = 14.sp)
            Text(points(total(d.date)), color = Sand, fontSize = 16.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 44.dp))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
    }
}

/** Flecha para cambiar de semana. Apagada cuando no hay más para ese lado. */
@Composable
private fun Arrow(icon: LineIcons, label: String, enabled: Boolean, shift: androidx.compose.ui.unit.Dp, onClick: () -> Unit) = Box(
    Modifier.offset(x = shift).size(44.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { LineIcon(icon, if (enabled) Sand else Dim, label, 20.dp) }
