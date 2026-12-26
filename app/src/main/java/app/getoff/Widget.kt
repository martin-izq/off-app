package app.getoff

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Typeface
import android.os.Bundle
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.view.View
import android.widget.RemoteViews
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

/** 2×2. El tamaño manda: estirado a lo ancho pasa solo al layout completo, igual que WidgetWide al achicarse. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = update(ctx)
    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = update(ctx)

    companion object {
        /** Refresca los dos widgets. Lo llaman sync() (worker de 15 min y la app) y el cambio de modo. */
        fun update(ctx: Context) {
            val mgr = AppWidgetManager.getInstance(ctx)
            val small = mgr.getAppWidgetIds(ComponentName(ctx, Widget::class.java))
            val wide = mgr.getAppWidgetIds(ComponentName(ctx, WidgetWide::class.java))
            if (small.isEmpty() && wide.isEmpty()) return
            val s = WidgetState.read(ctx)
            small.forEach { mgr.updateAppWidget(it, s.views(ctx, mgr.getAppWidgetOptions(it), 160)) }
            wide.forEach { mgr.updateAppWidget(it, s.views(ctx, mgr.getAppWidgetOptions(it), 330)) }
        }
    }
}

/** 4×2. */
class WidgetWide : AppWidgetProvider() {
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = Widget.update(ctx)
    override fun onAppWidgetOptionsChanged(ctx: Context, mgr: AppWidgetManager, id: Int, options: Bundle) = Widget.update(ctx)
}

/** Lo que muestran los widgets, leído del Store sin recalcular nada. */
internal class WidgetState(
    val dark: Boolean,
    val today: Int, // puntos hacia la meta (puede ser negativo)
    val goal: Int,
    val met: Boolean,
    val streak: Int,
    val week: List<Float>, // lun..dom: 1 cumplido, 0..1 hoy, -1 comodín, 0 nada
) {
    private val ink = if (dark) 0xFFF2F2EF.toInt() else 0xFF111111.toInt()
    private val muted = if (dark) 0xFF9A9A96.toInt() else 0xFF6B6B66.toInt()
    private val line = if (dark) 0xFF2A2A2D.toInt() else 0xFFE4E4DF.toInt()
    private val soft = if (dark) 0xFF4A2219.toInt() else 0xFFFFC9BB.toInt()

    /** El launcher da dos tamaños: acostado (ancho máximo, alto mínimo) y parado (al revés). El sistema elige. */
    fun views(ctx: Context, o: Bundle, defaultWidth: Int): RemoteViews {
        fun dp(key: String, default: Int) = o.getInt(key).takeIf { it > 0 } ?: default
        return RemoteViews(
            views(ctx, dp(AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH, defaultWidth), dp(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, 170)),
            views(ctx, dp(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, defaultWidth), dp(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 170)),
        )
    }

    /** Acá solo se decide qué entra; los tamaños los reparten los layouts con pesos y texto autoajustable. */
    fun views(ctx: Context, wDp: Int, hDp: Int): RemoteViews {
        val wide = wDp >= 250
        val short = hDp < 120 // una fila
        val shown = today.coerceAtLeast(0)
        val missing = (goal - today).coerceAtLeast(1)
        return RemoteViews(ctx.packageName, if (wide) R.layout.widget_wide else R.layout.widget).apply {
            setInt(R.id.root, "setBackgroundResource", if (dark) R.drawable.widget_bg_dark else R.drawable.widget_bg)
            setOnClickPendingIntent(
                R.id.root, PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE),
            )
            setTextViewText(R.id.brand, SpannableString("off.").apply { span(ForegroundColorSpan(ACCENT), 3) })
            setTextColor(R.id.brand, ink)
            val number = points(today).removePrefix("+") // como Hoy: puede ser negativo
            setTextViewText(R.id.today, SpannableString("$number/$goal").apply {
                span(ForegroundColorSpan(muted), number.length)
                span(RelativeSizeSpan(0.45f), number.length)
            })
            setTextColor(R.id.today, ink)
            setTextViewText(R.id.goal, when {
                met -> t("meta cumplida", "goal met")
                wide && !short -> t("hoy", "today") // lo que falta va en la línea de la derecha
                else -> t("hoy · faltan $missing", "today · $missing to go")
            })
            setTextColor(R.id.goal, muted)
            setTextViewText(R.id.streak, t("Racha $streak", "Streak $streak").let {
                SpannableString(it).apply {
                    span(ForegroundColorSpan(ACCENT), it.length - "$streak".length)
                    span(StyleSpan(Typeface.BOLD), it.length - "$streak".length)
                }
            })
            setTextColor(R.id.streak, muted)
            setViewVisibility(R.id.header, if (short) View.GONE else View.VISIBLE)
            removeAllViews(R.id.week)
            week.forEach { v ->
                addView(R.id.week, RemoteViews(ctx.packageName, R.layout.widget_day).apply {
                    setInt(R.id.track, "setColorFilter", if (v < 0f) soft else line)
                    setInt(R.id.fill, "setImageLevel", (v.coerceIn(0f, 1f) * 10_000).toInt())
                })
            }
            if (wide) {
                val full = if (short) View.GONE else View.VISIBLE
                setViewVisibility(R.id.brand, full)
                setViewVisibility(R.id.bar, full)
                setViewVisibility(R.id.todayLine, full)
                setTextColor(R.id.weekLabel, muted)
                setInt(R.id.barTrack, "setColorFilter", line)
                setInt(R.id.barFill, "setImageLevel", if (met) 10_000 else shown * 10_000 / goal.coerceAtLeast(1))
                // La misma cuenta que Hoy: un punto cada 30 min.
                setTextViewText(R.id.todayLine, when {
                    met -> t("Lo que sumes ahora va de yapa", "Anything else today is extra")
                    LocalTime.now().hour < WAKE_HOUR -> t("De 0 a 8 h no suma: es para dormir", "Midnight to 8 am doesn't count: that's for sleeping")
                    else -> t("Faltan $missing · con ${duration(missing * 30)} más de celu bloqueado llegás", "$missing to go · ${duration(missing * 30)} more with your phone locked")
                })
                setTextColor(R.id.todayLine, muted)
            } else {
                setViewVisibility(R.id.goal, if (short) View.GONE else View.VISIBLE)
            }
        }
    }

    private fun SpannableString.span(what: Any, from: Int) = setSpan(what, from, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

    companion object {
        const val ACCENT = 0xFFFF5A36.toInt()

        fun read(ctx: Context): WidgetState {
            val store = Store(ctx)
            val today = LocalDate.now()
            val d = store.load(today)
            val goal = d?.goal ?: store.goalFor(today)
            val frozen = store.frozen
            val monday = today.with(DayOfWeek.MONDAY)
            val week = (0..6).map { monday.plusDays(it.toLong()) }.map { date ->
                when {
                    date == today -> if (d?.met == true) 1f else ((d?.toGoal ?: 0).toFloat() / goal).coerceIn(0f, 0.99f)
                    date.isAfter(today) -> 0f
                    store.load(date)?.met == true -> 1f
                    date in frozen -> -1f
                    else -> 0f
                }
            }
            // Mismo criterio que la app: lo elegido con el logo manda; si no, el modo del sistema.
            val night = (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            return WidgetState(
                dark = store.darkMode ?: night,
                today = d?.toGoal ?: 0, goal = goal, met = d?.met == true,
                streak = streakBefore(store, today) + if (d?.met == true) 1 else 0,
                week = week,
            )
        }
    }
}
