package app.getoff

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import java.time.LocalDate
import java.time.format.DateTimeFormatter

// Las tarjetas de IRL: un ranking o el resultado de un switch off, en los mismos cuatro diseños que la semana.

/** Una persona de la tarjeta: `value` da el largo de la barra y `text` es lo que se lee. */
data class CardRow(val pos: Int, val name: String, val value: Int, val text: String, val me: Boolean)

data class IrlCard(
    val eyebrow: String,
    val date: String,
    val big: String, // mi puesto o mi tramo
    val line: String,
    val rows: List<CardRow>, // de mayor a menor
    val leaderLine: String, // debajo del nombre de quien va primero
    val totalName: String,
    val total: String,
)

/** Hasta `n` filas sin dejarme afuera: si estoy más abajo, ocupo la última. */
internal fun List<CardRow>.shown(n: Int): List<CardRow> {
    val mine = firstOrNull { it.me }
    return if (mine == null || take(n).any { it.me }) take(n) else take(n - 1) + mine
}

private fun LocalDate.short(pattern: String) = format(DateTimeFormatter.ofPattern(pattern, loc)).replace(".", "").uppercase(loc)
private fun hm(min: Int) = "${min / 60}:${"%02d".format(min % 60)}"

/** `rank` no puede estar vacío. */
fun rankCard(eyebrow: String, date: String, rank: List<Rank>, me: String): IrlCard {
    val mine = rank.firstOrNull { it.id == me }
    fun irl(n: Int) = t(if (n == 1) "1 punto IRL" else "${thousands(n)} puntos IRL", if (n == 1) "1 IRL point" else "${thousands(n)} IRL points")
    return IrlCard(
        eyebrow, date, mine?.let { ordinal(it.pos) } ?: "${rank.size}",
        mine?.let { t("con ${irl(it.points)}", "with ${irl(it.points)}") } ?: t(if (rank.size == 1) "persona" else "personas", if (rank.size == 1) "person" else "people"),
        rank.map { CardRow(it.pos, it.name, it.points, thousands(it.points), it.id == me) },
        t("en la punta con ${irl(rank.first().points)}", "in the lead with ${irl(rank.first().points)}"),
        t("PUNTOS IRL", "IRL POINTS"), thousands(rank.sumOf { it.points }),
    )
}

/** Solo quienes ya tienen su tramo: quien se fue antes sin cruzarse no aparece. */
fun resultCard(s: SwitchOff, me: String): IrlCard {
    val rows = s.result().filter { it.bestMin != null }
    val mine = rows.firstOrNull { it.id == me }?.bestMin ?: 0
    val without = t("sin agarrar el celu", "without touching a phone")
    return IrlCard(
        s.title(), s.from.day().short(t("EEE d MMM", "EEE, MMM d")), hm(mine), t("sin agarrar el celu", "without touching my phone"),
        rows.map { p -> CardRow(1 + rows.count { it.bestMin!! > p.bestMin!! }, p.name, p.bestMin!!, hm(p.bestMin), p.id == me) },
        "${duration(rows.firstOrNull()?.bestMin ?: 0)} $without",
        t("TOTAL SIN CELU", "TOTAL PHONE-FREE"), hm(rows.sumOf { it.bestMin!! }),
    )
}

/** La fecha de un ranking: hoy, o el mes si es de un mes. */
fun rankDate(month: java.time.YearMonth?) = month?.atDay(1)?.short("MMM yyyy") ?: LocalDate.now().short(t("d MMM", "MMM d"))

/** `scale` < 1 para las vistas previas del selector. */
fun renderIrl(ctx: Context, style: CardStyle, c: IrlCard, scale: Float = 1f): Bitmap {
    val bmp = Bitmap.createBitmap((W * scale).toInt(), (H * scale).toInt(), Bitmap.Config.ARGB_8888)
    val cv = Canvas(bmp)
    cv.scale(scale, scale)
    val ink = Pens(ctx)
    when (style) {
        CardStyle.NUMBER -> number(cv, ink, c)
        CardStyle.TICKET -> ticket(cv, ink, c)
        CardStyle.OFF -> lightsOff(cv, ink, c)
        CardStyle.POSTER -> poster(cv, ink, c)
    }
    return bmp
}

/** A · Número: mi puesto o mi tramo gigante y una barra por persona, la mía en naranja. */
private fun number(cv: Canvas, ink: Pens, c: IrlCard) {
    val m = 96f
    cv.drawColor(GROUND)
    cv.wordmark(ink, m, 190f, 84f, INK, ORANGE)
    cv.drawText(c.date, W - m, 186f, ink.mono(32f, MUTED, 0.02f, Paint.Align.RIGHT))
    cv.drawText(c.eyebrow, m, 480f, ink.sans(56f, MUTED, 500, -0.01f).fit(c.eyebrow, W - 2 * m))
    cv.drawText(c.big, m - 14f, 890f, ink.sans(if (c.big.length > 3) 400f else 440f, INK, 700, -0.07f).fit(c.big, W - 2 * m))
    cv.drawText(c.line, m, 1016f, ink.sans(64f, INK, 500, -0.02f).fit(c.line, W - 2 * m))

    val bars = c.rows.shown(12)
    val gap = 20f
    // Con dos o tres personas la barra no se vuelve un bloque.
    val col = ((W - 2 * m - (bars.size - 1) * gap) / bars.size).coerceAtMost(200f)
    val floor = 1570f
    val most = maxOf(bars.maxOf { it.value }, 1)
    bars.forEachIndexed { i, r ->
        val x = m + i * (col + gap)
        val h = (r.value.toFloat() / most * 420f).coerceAtLeast(17f)
        cv.drawRoundRect(RectF(x, floor - h, x + col, floor), 18f, 18f, ink.fill(if (r.me) ORANGE else HAIR))
    }
    cv.footer(ink, m, INK, MUTED)
}

/** B · Ticket: un recibo, un renglón por persona. */
private fun ticket(cv: Canvas, ink: Pens, c: IrlCard) {
    cv.drawColor(TABLE)
    val rows = c.rows.shown(14)
    val left = 110f
    val right = W - left
    val x0 = left + 64f
    val x1 = right - 64f
    val cx = W / 2f
    val paperH = 930f + rows.size * 62f
    val top = (H - paperH) / 2
    cv.save()
    cv.rotate(-1.5f, cx, H / 2f)
    cv.paper(ink, left, top, right, top + paperH)
    val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK; strokeWidth = 4f; pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f) }

    var y = top + 180f
    cv.wordmark(ink, cx, y, 120f, INK, ORANGE, center = true)
    y += 76f
    val eyebrow = c.eyebrow.uppercase(loc)
    cv.drawText(eyebrow, cx, y, ink.mono(32f, INK, 0.08f, Paint.Align.CENTER).fit(eyebrow, x1 - x0))
    y += 50f
    cv.drawText(c.date, cx, y, ink.mono(28f, MUTED, align = Paint.Align.CENTER))
    y += 50f
    cv.drawLine(x0, y, x1, y, dash)
    y += 70f
    rows.forEach { r ->
        val v = ink.mono(36f, INK, align = Paint.Align.RIGHT)
        cv.drawText("${r.pos}", x0, y, ink.mono(36f, INK))
        val name = ink.mono(36f, INK)
        cv.drawText(name.cut(r.name.uppercase(loc), x1 - x0 - 70f - v.measureText(r.text) - 30f), x0 + 70f, y, name)
        cv.drawText(r.text, x1, y, v)
        y += 62f
    }
    y -= 14f
    cv.drawLine(x0, y, x1, y, dash)
    y += 120f
    cv.drawText(c.totalName, x0, y, ink.sans(40f, INK, 600))
    cv.drawText(c.total, x1, y, ink.sans(100f, INK, 700, -0.04f, Paint.Align.RIGHT))
    y += 50f
    cv.drawLine(x0, y, x1, y, dash)
    y += 70f
    cv.drawText(t("GRACIAS POR NO SCROLLEAR", "THANKS FOR NOT SCROLLING"), cx, y, ink.mono(34f, INK, 0.06f, Paint.Align.CENTER))
    // Código de barras decorativo: sale de los números de cada persona.
    y += 40f
    val bars = List(32) { i -> 4f + (rows[i % rows.size].value / (1 + i / rows.size) + i) % 4 * 3f }
    var x = cx - (bars.sum() + bars.size * 6f) / 2
    bars.forEach { b -> cv.drawRect(x, y, x + b, y + 100f, ink.fill(INK)); x += b + 6f }
    y += 150f
    cv.drawText(LANDING.uppercase(), cx, y, ink.mono(26f, MUTED, 0.2f, Paint.Align.CENTER))
    cv.restore()
}

/** C · Apagado: la pantalla negra, quien va primero en grande y los demás abajo. */
private fun lightsOff(cv: Canvas, ink: Pens, c: IrlCard) {
    val m = 96f
    val cx = W / 2f
    cv.drawColor(NIGHT)
    cv.glow(ink, cx, 400f)
    val eyebrow = c.eyebrow.uppercase(loc)
    cv.drawText(eyebrow, cx, 677f, ink.mono(32f, NIGHT_MUTED, 0.08f, Paint.Align.CENTER).fit(eyebrow, W - 2 * m))
    val rows = c.rows.shown(9)
    val leader = rows.first()
    cv.drawText(leader.name, cx, 960f, ink.sans(270f, NIGHT_INK, 700, -0.06f, Paint.Align.CENTER).fit(leader.name, W - 2 * m))
    cv.drawText(c.leaderLine, cx, 1075f, ink.sans(52f, NIGHT_BODY, align = Paint.Align.CENTER).fit(c.leaderLine, W - 2 * m))
    rows.drop(1).forEachIndexed { i, r ->
        val y = 1220f + i * 54f
        val v = ink.sans(38f, NIGHT_MUTED, align = Paint.Align.RIGHT)
        val name = ink.sans(38f, if (r.me) NIGHT_INK else NIGHT_MUTED)
        cv.drawText("${r.pos}", 230f, y, ink.sans(38f, NIGHT_FAINT))
        cv.drawText(name.cut(r.name, 620f - 64f - v.measureText(r.text) - 24f), 294f, y, name)
        cv.drawText(r.text, W - 230f, y, v)
    }
    cv.nightFooter(ink, m)
}

/** D · Póster: el podio en grande sobre naranja. */
private fun poster(cv: Canvas, ink: Pens, c: IrlCard) {
    val m = 88f
    cv.drawColor(ORANGE)
    cv.wordmark(ink, m, 190f, 84f, INK, GROUND)
    cv.drawText(c.date, W - m, 186f, ink.mono(32f, INK, 0.04f, Paint.Align.RIGHT))
    cv.drawText(c.eyebrow, m, 430f, ink.sans(76f, INK, 700, -0.03f).fit(c.eyebrow, W - 2 * m))
    var y = 500f
    c.rows.take(3).forEachIndexed { i, r ->
        val color = if (i == 0) GROUND else INK
        val pos = ink.sans(72f, color, 700)
        val x = m + pos.measureText("${r.pos}") + 28f
        val name = ink.sans(listOf(230f, 180f, 150f)[i], color, 800, -0.06f).fit(r.name, W - 60f - x)
        y += name.textSize * 0.86f
        cv.drawText("${r.pos}", m, y, pos)
        cv.drawText(r.name, x, y, name)
        y += name.textSize * 0.14f + 44f
    }
    val rest = c.rows.drop(3)
    if (rest.isNotEmpty()) {
        cv.drawRect(m, 1400f, W - m, 1404f, ink.fill(INK))
        val p = ink.sans(44f, INK, 500)
        // Los espacios de cada persona son duros: una línea nunca corta un nombre.
        val lines = p.wrap(rest.joinToString("  ·  ") { "${it.pos} ${it.name}".replace(' ', '\u00a0') }, W - 2 * m)
        lines.take(3).forEachIndexed { i, l -> cv.drawText(p.cut(l.removePrefix("· ") + if (i == 2 && lines.size > 3) "…" else "", W - 2 * m), m, 1476f + i * 64f, p) }
    }
    cv.footer(ink, m, INK, INK)
}
