package app.getoff

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.graphics.asImageBitmap
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.journeyapps.barcodescanner.BarcodeEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// Paleta «off.» (canvas «Desenchufe — UI/UX», 7 · Nueva identidad › A · Pausa). Un solo acento, naranja en los dos modos.
@Immutable
internal data class Palette(
    val bg: Color, val card: Color, val track: Color, val dim: Color,
    val ink: Color, val muted: Color, val body: Color, val faint: Color, val line: Color,
    val mossLight: Color, val shield: Color, val irl: Color, val errBg: Color, val errFg: Color,
)

internal val LightPalette = Palette(
    bg = Color(0xFFF4F4F0), card = Color(0xFFFFFFFF), track = Color(0xFFE2E2DC), dim = Color(0xFFCFCFC8),
    ink = Color(0xFF121212), muted = Color(0xFF6E6E68), body = Color(0xFF3A3A36), faint = Color(0xFF8A8A84), line = Color(0xFFE2E2DC),
    mossLight = Color(0xFFFFA690), shield = Color(0xFFFFC9BB), irl = Color(0xFFC2410C), errBg = Color(0xFFFFEDE6), errFg = Color(0xFFB23A12),
)

internal val DarkPalette = Palette(
    bg = Color(0xFF0E0E0E), card = Color(0xFF1A1A1A), track = Color(0xFF2A2A28), dim = Color(0xFF3A3A3D),
    ink = Color(0xFFF2F2EE), muted = Color(0xFF9A9A94), body = Color(0xFFC9C9C4), faint = Color(0xFF74746F), line = Color(0xFF2A2A28),
    mossLight = Color(0xFFFF9C85), shield = Color(0xFF4A2219), irl = Color(0xFFFF8A5C), errBg = Color(0xFF2A1A16), errFg = Color(0xFFFF8A70),
)

internal val LocalPalette = staticCompositionLocalOf { LightPalette }

/** Cambia de modo desde el punto del logo (posición en la raíz). Null: sin interruptor. */
internal val LocalToggleDark = compositionLocalOf<((Offset) -> Unit)?> { null }

// Los nombres de siempre, leídos de la paleta: solo dentro de la composición (en un Canvas, capturarlos antes).
internal val Bg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.bg
internal val Card: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.card
internal val SheetBg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.bg // las tarjetas van encima, en Card
internal val Track: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.track
internal val Track2: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.track
internal val Dim: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.dim
internal val Sand: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.ink // tinta: texto principal
internal val Muted: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.muted
internal val Body: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.body
internal val Faint: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.faint // lo que todavía no se ganó
internal val Line: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.line // separador entre filas
internal val ErrBg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.errBg
internal val ErrFg: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.errFg
// Un color por familia de puntos, igual en toda la app y en los dos modos.
internal val Accent = Color(0xFFFF5A36) // celu bloqueado; también meta y racha
internal val Move = Color(0xFF3F7FE0) // pasos y ejercicio
internal val Social = Color(0xFFC28A1E) // redes y desbloqueos
internal val Ember = Accent // meta y racha
internal val MossLight: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.mossLight // bloque a medias
internal val Irl: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.irl // IRL
internal val Shield: Color @Composable @ReadOnlyComposable get() = LocalPalette.current.shield // comodín

/** Lo que suma, en el orden en que se apila. Cada fuente con su color en toda la app. */
@Composable
@ReadOnlyComposable
internal fun Day.sources() = listOf(
    blocks + restBonus + sessionBonus to Accent, stepBonus + exerciseBonus to Move, unlockBonus to Social,
)

/** Español si el sistema está en español; si no, inglés. Se lee cada vez: cambiar el idioma recrea la app. */
internal val isEs get() = Locale.getDefault().language == "es"
// ponytail: textos en pares español/inglés al lado de donde se usan; pasar a strings.xml si llega un tercer idioma.
internal fun t(es: String, en: String) = if (isEs) es else en
/** Formato de fechas y números del idioma de los textos. */
internal val loc: Locale get() = if (isEs) Locale.forLanguageTag("es-AR") else Locale.US

/** Geist, variable: un archivo para todos los pesos. */
@OptIn(androidx.compose.ui.text.ExperimentalTextApi::class)
internal val Geist = androidx.compose.ui.text.font.FontFamily(
    listOf(400, 500, 600, 700, 800).map { w ->
        androidx.compose.ui.text.font.Font(
            R.font.geist, FontWeight(w),
            variationSettings = androidx.compose.ui.text.font.FontVariation.Settings(androidx.compose.ui.text.font.FontVariation.weight(w)),
        )
    },
)
internal fun LocalDate.label(pattern: String) =
    format(DateTimeFormatter.ofPattern(pattern, loc)).replace(".", "").replaceFirstChar { it.uppercase() }

internal fun clock(millis: Long): String = java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault())
    .toLocalTime().format(DateTimeFormatter.ofPattern("HH:mm"))

/** Fecha o título a la izquierda, datos chicos a la derecha. */
@Composable
internal fun Header(title: String, onClick: (() -> Unit)? = null, right: @Composable RowScope.() -> Unit) =
    Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f)
            .then(if (onClick != null) Modifier.heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick).wrapContentHeight(Alignment.CenterVertically) else Modifier))
        right()
    }

@Composable
/**
 * Una fila: punto de color, nombre, detalle y valor. `faint`: todavía no se ganó (punto hueco, apagado).
 * Sin color ni `faint`: fila neutra, sin punto.
 */
internal fun Source(
    color: Color?, label: String, hint: String, value: String,
    last: Boolean = false, faint: Boolean = false, chevron: Boolean = false, onClick: (() -> Unit)? = null,
) {
    val fg = if (faint) Faint else Sand
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 44.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (color != null) Box(Modifier.size(6.dp).clip(CircleShape).background(color))
            else if (faint) Box(Modifier.size(6.dp).clip(CircleShape).border(1.dp, Faint, CircleShape))
            Text(label, color = fg, fontSize = 15.sp, modifier = Modifier.weight(1f))
            if (hint.isNotEmpty()) Text(hint, color = if (faint) Faint else Muted, fontSize = 13.sp)
            if (value.isNotEmpty()) Text(value, color = fg, fontSize = 15.sp, fontWeight = FontWeight.SemiBold,
                textAlign = TextAlign.End, modifier = Modifier.widthIn(min = 36.dp))
            if (chevron) Text("›", color = Faint, fontSize = 16.sp)
        }
        if (!last) Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
    }
}

/** «off.»: el nombre con el punto en el color de acento. */
@Composable
internal fun Wordmark(modifier: Modifier = Modifier) {
    // Easter egg: tocarlo apaga o prende la luz. Sin ripple, para que no se note.
    val toggle = LocalToggleDark.current
    val dark = LocalPalette.current == DarkPalette
    var dot by remember { mutableStateOf(Offset.Zero) }
    Row(modifier.then(if (toggle == null) Modifier else Modifier.clickable(
        interactionSource = null, indication = null, role = Role.Button,
        onClickLabel = if (dark) t("Prender la luz", "Lights on") else t("Apagar la luz", "Lights off"),
    ) { toggle(dot) })) { OffMark(24.sp, Sand) { dot = it } }
}

/** «off.» con el punto redondo, en acento: el punto de Geist es cuadrado. `onDot`: dónde quedó el punto, en la raíz. */
@Composable
internal fun OffMark(size: androidx.compose.ui.unit.TextUnit, ink: Color, modifier: Modifier = Modifier, dot: Color = Accent, onDot: (Offset) -> Unit = {}) {
    var layout by remember { mutableStateOf<androidx.compose.ui.text.TextLayoutResult?>(null) }
    val r = size * 0.1f
    fun center(l: androidx.compose.ui.text.TextLayoutResult, px: Float) = Offset(l.getLineRight(0) + px * 1.3f, l.firstBaseline - px)
    Text("off", color = ink, fontSize = size, lineHeight = size, fontWeight = FontWeight.ExtraBold, letterSpacing = size * -0.05f,
        onTextLayout = { layout = it },
        modifier = modifier.semantics { contentDescription = "off." }
            .drawWithContent {
                drawContent()
                val px = r.toPx()
                layout?.let { drawCircle(dot, px, center(it, px)) }
            }
            .onGloballyPositioned { c -> layout?.let { l -> onDot(c.positionInRoot() + Offset(l.getLineRight(0), l.firstBaseline)) } }
            .padding(end = with(androidx.compose.ui.platform.LocalDensity.current) { (r * 2.6f).toDp() }))
}

private fun ring(x: Double, y: Double, r: Double) = "M${x - r} ${y}a$r $r 0 1 0 ${2 * r} 0a$r $r 0 1 0 ${-2 * r} 0"

/** `path`: el dibujo en una grilla de 24, como en el diseño. Sin él, se dibuja en [LineIcon]. */
enum class LineIcons(val path: String? = null) {
    GEAR, TODAY, RONDA, HISTORY,
    LOCK("M7.5 10.5h9a2.5 2.5 0 0 1 2.5 2.5v5a2.5 2.5 0 0 1 -2.5 2.5h-9a2.5 2.5 0 0 1 -2.5 -2.5v-5a2.5 2.5 0 0 1 2.5 -2.5zM8.5 10.5V7.5a3.5 3.5 0 0 1 7 0v3"),
    PEOPLE(ring(9.0, 8.0, 3.5) + "M2.5 20c.8-3.6 3.4-5.5 6.5-5.5s5.7 1.9 6.5 5.5" + ring(17.0, 9.0, 2.8) + "M17.5 14.6c2.2.4 3.6 2.1 4 5.4"),
    EYE("M2.5 12s3.5-6.5 9.5-6.5 9.5 6.5 9.5 6.5-3.5 6.5-9.5 6.5S2.5 12 2.5 12z" + ring(12.0, 12.0, 2.8)),
    EYE_OFF("M3 3l18 18M10.6 5.6A9.7 9.7 0 0 1 12 5.5c6 0 9.5 6.5 9.5 6.5a17 17 0 0 1-3 3.8M6.2 6.9C3.8 8.6 2.5 12 2.5 12s3.5 6.5 9.5 6.5c1.6 0 3-.4 4.2-1"),
    PERSON(ring(12.0, 8.0, 4.0) + "M4.5 20.5c1-4 4-6 7.5-6s6.5 2 7.5 6"),
    TARGET(ring(12.0, 12.0, 9.0) + ring(12.0, 12.0, 5.0) + ring(12.0, 12.0, 1.0)),
    BELL("M6 16V11a6 6 0 0 1 12 0v5l1.5 2h-15zM10 20.5a2 2 0 0 0 4 0"),
    SHIELD("M12 3l7.5 3v5.5c0 4.5-3.2 8-7.5 9.5-4.3-1.5-7.5-5-7.5-9.5V6z"),
    HELP(ring(12.0, 12.0, 9.0) + "M9.6 9.3a2.5 2.5 0 0 1 4.8.9c0 1.7-2.4 2.2-2.4 3.6M12 17v.2"),
    BACK("M15 6l-6 6 6 6"), CLOSE("M6 6l12 12M18 6 6 18"), NEXT("M9 6l6 6-6 6"), CHECK("M5 12.5l4.5 4.5L19 7.5"),
    COPY("M12 3.5V15M7.5 10.5 12 15l4.5-4.5M5 15.5v2a3 3 0 0 0 3 3h8a3 3 0 0 0 3-3v-2"),
    SHARE("M12 15V3.5M7.5 8 12 3.5 16.5 8M5 12.5v5a3 3 0 0 0 3 3h8a3 3 0 0 0 3-3v-5"),
}

/** Íconos de línea propios, del mismo trazo que la tipografía: dos rayas, un círculo, dos círculos, barras. */
@Composable
internal fun LineIcon(icon: LineIcons, color: Color, label: String, size: androidx.compose.ui.unit.Dp = 24.dp) {
    val path = remember(icon) { icon.path?.let { androidx.compose.ui.graphics.vector.PathParser().parsePathString(it).toPath() } }
    // Sin nombre es adorno: el lector de pantalla lo saltea.
    Canvas(Modifier.size(size).then(if (label.isEmpty()) Modifier else Modifier.semantics { contentDescription = label })) {
        val w = 1.8.dp.toPx()
        val u = this.size.width / 24
        if (path != null) {
            scale(u, Offset.Zero) { drawPath(path, color, style = Stroke(w / u, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round)) }
            return@Canvas
        }
        fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
            drawLine(color, androidx.compose.ui.geometry.Offset(x1 * u, y1 * u), androidx.compose.ui.geometry.Offset(x2 * u, y2 * u), w, StrokeCap.Round)
        fun ring(x: Float, y: Float, r: Float) =
            drawCircle(color, r * u, androidx.compose.ui.geometry.Offset(x * u, y * u), style = Stroke(w))
        when (icon) {
            LineIcons.GEAR -> {
                ring(12f, 12f, 3f)
                // Ocho dientes: el contorno alterna entre dos radios.
                val path = androidx.compose.ui.graphics.Path()
                for (i in 0 until 32) {
                    val r = (if (i % 4 < 2) 9.4f else 7.2f) * u
                    val at = Math.toRadians((i - 0.5) * 360.0 / 32)
                    val x = center.x + r * kotlin.math.cos(at).toFloat()
                    val y = center.y + r * kotlin.math.sin(at).toFloat()
                    if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                path.close()
                drawPath(path, color, style = Stroke(w, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            }
            LineIcons.TODAY -> { ring(12f, 12f, 8f); drawCircle(color, 2.2f * u, center) }
            LineIcons.RONDA -> { ring(9f, 12f, 5.5f); ring(15f, 12f, 5.5f) }
            LineIcons.HISTORY -> { line(6f, 19f, 6f, 13f); line(12f, 19f, 12f, 6f); line(18f, 19f, 18f, 10f) }
            else -> {}
        }
    }
}

@Composable
internal fun TextLink(text: String, onClick: () -> Unit) = Text(
    text, color = Muted, fontSize = 14.sp,
    modifier = Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(8.dp)).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 6.dp, vertical = 12.dp),
)

internal fun signed(n: Int) = if (n > 0) "+$n" else "$n"
/** Como [signed], con el signo menos tipográfico. */
internal fun points(n: Int) = if (n < 0) "−${-n}" else signed(n)

internal fun ago(millis: Long): String {
    val days = java.time.temporal.ChronoUnit.DAYS.between(
        java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalDate(), LocalDate.now())
    return when (days) {
        0L -> t("hoy", "today")
        1L -> t("ayer", "yesterday")
        else -> t("hace $days días", "$days days ago")
    }
}

@Composable
internal fun Qr(text: String) {
    val bmp = remember(text) {
        BarcodeEncoder().encodeBitmap(text, BarcodeFormat.QR_CODE, 720, 720, mapOf(EncodeHintType.MARGIN to 0))
    }
    Box(Modifier.size(264.dp).clip(RoundedCornerShape(20.dp)).background(Color.White).padding(16.dp)) {
        Image(bmp.asImageBitmap(), contentDescription = t("Código QR", "QR code"), modifier = Modifier.fillMaxSize())
    }
}

@Composable
internal fun TextAction(text: String, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().height(48.dp).clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Text(text, color = Muted, fontSize = 15.sp) }

// ---------- Piezas ----------

internal fun thousands(n: Int) = String.format(loc, "%,d", n)
internal fun times(m: Double) = "×" + String.format(loc, "%.1f", m).removeSuffix(",0").removeSuffix(".0")
internal fun hours(goal: Int) = duration(goal * 30)
internal fun duration(min: Int) = when {
    min < 60 -> "$min min"
    min % 60 == 0 -> "${min / 60} h"
    else -> "${min / 60} h ${min % 60} min"
}
internal fun breakdown(d: Day) = buildList {
    add(t("${d.blocks} bloques", "${d.blocks} blocks"))
    if (d.restBonus > 0) add(t("${d.restBonus} por descanso", "${d.restBonus} from rest"))
    if (d.unlockBonus > 0) add(t("${d.unlockBonus} por desbloqueos", "${d.unlockBonus} from unlocks"))
    if (d.stepBonus > 0) add(t("${d.stepBonus} por pasos", "${d.stepBonus} from steps"))
    if (d.exerciseBonus > 0) add(t("${d.exerciseBonus} por ejercicio", "${d.exerciseBonus} from exercise"))
    if (d.sessionBonus > 0) add(t("${d.sessionBonus} por sesiones", "${d.sessionBonus} from sessions"))
    if (d.socialPenalty > 0) add(t("−${d.socialPenalty} por redes", "−${d.socialPenalty} from social media"))
    if (d.goalBonus > 0) add(t("${d.goalBonus} por meta", "${d.goalBonus} from the goal"))
}.joinToString(", ")

@Composable
internal fun Title(text: String, size: Int) =
    Text(text, color = Sand, fontSize = size.sp, lineHeight = (size * 1.05).sp, fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(bottom = 16.dp))

@Composable
internal fun Para(text: String) = Text(text, color = Body, fontSize = 17.sp, lineHeight = 25.sp)

@Composable
internal fun Rule(accent: Color, title: String, body: String) {
    CardBox(Modifier.padding(bottom = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(accent))
            Text(title, color = Sand, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(body, color = Body, fontSize = 15.sp, lineHeight = 22.sp)
    }
}

@Composable
internal fun CardBox(
    modifier: Modifier = Modifier,
    color: Color = Card,
    content: @Composable ColumnScope.() -> Unit,
) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color).padding(horizontal = 20.dp, vertical = 18.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
    content = content,
)

@Composable
internal fun CardBox(color: Color, content: @Composable ColumnScope.() -> Unit) = CardBox(Modifier, color, content)

@Composable
internal fun Stepper(
    value: Int,
    caption: String,
    range: IntRange = GOAL_MIN..GOAL_MAX,
    step: Int = 1,
    what: String = t("meta", "goal"),
    onChange: (Int) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Card).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RoundButton("−", t("Bajar $what", "Lower $what")) { onChange((value - step).coerceIn(range)) }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$value", color = Sand, fontSize = 56.sp, fontWeight = FontWeight.Bold, lineHeight = 56.sp)
            Text(caption, color = Muted, fontSize = 14.sp)
        }
        RoundButton("+", t("Subir $what", "Raise $what")) { onChange((value + step).coerceIn(range)) }
    }
}

@Composable
internal fun RoundButton(symbol: String, label: String, onClick: () -> Unit) = Box(
    Modifier.size(56.dp).clip(CircleShape).background(Track2)
        .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Text(symbol, color = Sand, fontSize = 28.sp) }

@Composable
internal fun PrimaryButton(text: String, enabled: Boolean = true, color: Color = Sand, dot: Color? = null, onClick: () -> Unit) = Row(
    Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(if (enabled) color else Track2)
        .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
    horizontalArrangement = Arrangement.Center,
    verticalAlignment = Alignment.CenterVertically,
) {
    if (dot != null && enabled) Box(Modifier.padding(end = 10.dp).size(8.dp).clip(CircleShape).background(dot))
    Text(text, color = if (enabled) Bg else Muted, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun OutlineButton(text: String, onClick: () -> Unit) = Box(
    Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).border(1.5.dp, Sand, CircleShape).clickable(role = Role.Button, onClick = onClick),
    contentAlignment = Alignment.Center,
) { Text(text, color = Sand, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }

/** Un segmento por punto de la meta; los ganados, en acento. */
@Composable
internal fun Segments(done: Int, total: Int) = Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(if (total > 16) 2.dp else 4.dp)) {
    repeat(total) { i -> Box(Modifier.weight(1f).height(12.dp).clip(CircleShape).background(if (i < done) Accent else Track)) }
}

/** Fila de familia: punto, título con su detalle abajo, puntos y chevron. Con `action`, todavía falta activarla. */
@Composable
internal fun FamilyRow(color: Color, title: String, sub: String, points: Int, action: String? = null, onClick: () -> Unit) = Column {
    Row(Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(if (action == null) color else color.copy(alpha = 0.35f)))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = if (action == null) Sand else Muted, fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
            Text(sub, color = Muted, fontSize = 14.sp, lineHeight = 18.sp)
        }
        if (action == null) Text(points(points), color = Sand, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        else Text(action, color = Sand, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline)
        Text("›", color = Muted, fontSize = 18.sp)
    }
    Box(Modifier.fillMaxWidth().height(1.dp).background(Line))
}

@Composable
internal fun KeyValue(key: String, value: String, color: Color = Sand) = Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
    Text(key, color = Body, fontSize = 15.sp, modifier = Modifier.weight(1f))
    Text(value, color = color, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun DetailRow(title: String, sub: String, value: String, color: Color) = Row(
    Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(vertical = 6.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Column(Modifier.weight(1f)) {
        Text(title, color = Sand, fontSize = 16.sp)
        Text(sub, color = Muted, fontSize = 13.sp)
    }
    Text(value, color = color, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
}
