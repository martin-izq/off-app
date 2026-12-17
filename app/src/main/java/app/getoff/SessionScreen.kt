package app.getoff

import android.app.Activity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Avisa a Home que hay una pantalla negra a la vista, para esconder las pestañas. */
internal val LocalNight = androidx.compose.runtime.compositionLocalOf<(Boolean) -> Unit> { {} }

/** Cuánto hay que apretar para cortar algo que está en curso. */
private const val HOLD_MS = 1_500

/**
 * Pantalla negra de lo que está en curso, en los dos modos. El tema y los íconos de las barras quedan en oscuro
 * mientras está a la vista.
 */
@Composable
internal fun Night(content: @Composable () -> Unit) {
    val light = LocalPalette.current != DarkPalette
    val view = LocalView.current
    val window = (LocalContext.current as? Activity)?.window
    val night = LocalNight.current
    DisposableEffect(Unit) {
        night(true)
        onDispose { night(false) }
    }
    DisposableEffect(light) {
        val bars = window?.let { WindowCompat.getInsetsController(it, view) }
        fun set(light: Boolean) { bars?.isAppearanceLightStatusBars = light; bars?.isAppearanceLightNavigationBars = light }
        set(false)
        onDispose { set(light) }
    }
    CompositionLocalProvider(LocalPalette provides DarkPalette) {
        Box(Modifier.fillMaxSize().background(Color(0xFF0B0B0B)).safeDrawingPadding()) { content() }
    }
}

/** Sesión en curso. Se ve al arrancar, hasta bloquear: abrir el celu después la corta. */
@Composable
internal fun SessionScreen(start: Long, minutes: Int, onEnd: () -> Unit, onCancel: () -> Unit) = Night {
    val end = start + minutes * 60_000L
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(start) {
        while (now < end) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
        onEnd()
    }
    val left = ((end - now + 59_999) / 60_000).toInt().coerceAtLeast(0)
    val blocks = minutes / 30
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp).padding(bottom = 24.dp)) {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 44.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(t("Sesión de ${duration(minutes)}", "${duration(minutes)} session"), color = Muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Box(Modifier.size(8.dp).clip(CircleShape).background(Accent))
            Text(t("En curso", "In progress"), color = Sand, fontSize = 14.sp, modifier = Modifier.padding(start = 8.dp))
        }
        Text(t("Quedan", "Left"), color = Muted, fontSize = 16.sp, modifier = Modifier.padding(top = 40.dp))
        Text("${left / 60}:${"%02d".format(left % 60)}", color = Sand, fontSize = 128.sp, lineHeight = 132.sp, fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-6).sp, maxLines = 1)
        Row(Modifier.padding(top = 36.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (blocks == 1) t("1 bloque de 30 min", "One 30 min block") else t("$blocks bloques de 30 min", "$blocks blocks of 30 min"), color = Sand, fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text(t("termina ${clock(end)}", "ends ${clock(end)}"), color = Muted, fontSize = 15.sp)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            repeat(blocks) { i ->
                Box(Modifier.weight(1f).height(12.dp).clip(CircleShape).background(Track)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(((now - start).toFloat() / BLOCK_MS - i).coerceIn(0f, 1f)).background(Accent))
                }
            }
        }
        Text(t("Si no lo tocás hasta el final, cada bloque vale doble.", "Don't touch it until the end and each block counts double."), color = Muted, fontSize = 14.sp,
            lineHeight = 19.sp, modifier = Modifier.padding(top = 10.dp))
        Spacer(Modifier.weight(1f))
        Text(t("Bloqueá el celu. Te avisamos cuando termine.", "Lock your phone. We'll let you know when it's done."), color = Muted, fontSize = 15.sp, lineHeight = 20.sp,
            textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
        HoldButton(t("Mantené apretado para cancelar", "Hold to cancel"), onCancel)
    }
}

/** Botón que hay que mantener apretado: un anillo se va llenando y recién al completarse hace algo. */
@Composable
internal fun HoldButton(text: String, onHeld: () -> Unit) {
    val fill = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val held by rememberUpdatedState(onHeld)
    Box(
        Modifier.fillMaxWidth().height(56.dp).border(1.5.dp, Dim, CircleShape)
            .drawWithContent {
                drawContent()
                if (fill.value == 0f) return@drawWithContent
                val w = 3.dp.toPx()
                val ring = Path().apply {
                    addRoundRect(RoundRect(Rect(Offset(w / 2, w / 2), Size(size.width - w, size.height - w)), CornerRadius(size.height / 2)))
                }
                val measure = PathMeasure().apply { setPath(ring, false) }
                val part = Path().also { measure.getSegment(0f, measure.length * fill.value, it, true) }
                drawPath(part, Accent, style = Stroke(w, cap = StrokeCap.Round))
            }
            // Con lector de pantalla no se puede mantener apretado: alcanza con el doble toque.
            .semantics { role = Role.Button; onClick(text) { held(); true } }
            .pointerInput(Unit) {
                detectTapGestures(onPress = {
                    val job = scope.launch {
                        fill.animateTo(1f, tween(HOLD_MS, easing = LinearEasing))
                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                        held()
                    }
                    tryAwaitRelease()
                    if (fill.value < 1f) {
                        job.cancel()
                        scope.launch { fill.animateTo(0f, tween(200)) }
                    }
                })
            },
        contentAlignment = Alignment.Center,
    ) { Text(text, color = Sand, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
}
