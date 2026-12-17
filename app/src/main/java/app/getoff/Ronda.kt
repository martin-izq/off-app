package app.getoff

import kotlin.math.max
import kotlin.math.min

// IRL: el pozo de cada grupo se salda en persona. Todo es determinista: cada celu calcula lo mismo con los mismos datos.

const val UNLOCK_FINE = 5 // cada desbloqueo en una juntada pone esto en el pozo
const val LATE_MS = 10 * 60_000L // quien se suma dentro de los primeros 10 min cuenta como si hubiera estado desde el principio
const val SETTLE_IN_MS = 5 * 60_000L // lo que tiene quien llega tarde para dejar el celu sin cortarles el bloque a los demás

/** Lo que cada uno lleva a un encuentro: lo ganado y lo que debe al pozo desde que saldó por última vez. */
data class Summary(val id: String, val earned: Int, val debt: Int)

/**
 * Reparte las deudas de los presentes entre los presentes, en proporción a lo ganado.
 * Lo que debe cada uno ya se le descontó de su total al pasarse de redes: acá solo se cobra la parte.
 * Si nadie ganó nada, el pozo queda para el próximo encuentro (vacío = sin reparto).
 */
fun settle(present: List<Summary>): Map<String, Int> {
    val pot = present.sumOf { it.debt }
    val totalEarned = present.sumOf { max(0, it.earned) }
    if (pot == 0 || totalEarned == 0) return emptyMap()
    val sorted = present.sortedBy { it.id }
    val shares = sorted.associate { it.id to pot * max(0, it.earned) / totalEarned }.toMutableMap()
    // El resto del redondeo va al que más ganó; empate, al primer id.
    val top = sorted.maxBy { it.earned }.id
    shares[top] = shares.getValue(top) + pot - shares.values.sum()
    return shares
}

/** Intervalos en que todos tenían el celu bloqueado dentro de [from, to). */
fun allLocked(lockedByMember: List<List<LongRange>>, from: Long, to: Long): List<LongRange> =
    lockedByMember.fold(listOf(from..to)) { acc, member ->
        acc.flatMap { a ->
            member.mapNotNull { b ->
                val s = max(a.first, b.first)
                val e = min(a.last, b.last)
                if (e > s) s..e else null
            }
        }
    }

/** Bonus de juntada: los bloques de 30 min con todos bloqueados cuentan otra vez. */
fun togetherBonus(lockedByMember: List<List<LongRange>>, from: Long, to: Long): Int =
    blockPoints(allLocked(lockedByMember, from, to))

/** Desde cuándo cuenta alguien que entró en `at`: si fue al principio, desde el arranque; si no, desde que llegó. */
fun sinceFor(from: Long, at: Long) = if (at - from <= LATE_MS) from else at

/** Desde cuándo participa: al llegar tarde, desde que bloquea por primera vez, con un tope para que bloquee. */
private fun Member.joinsAt(from: Long): Long =
    if (since <= from) from else min(since + SETTLE_IN_MS, max(since, locked.filter { it.last > since }.minOfOrNull { it.first } ?: Long.MAX_VALUE))

/** Bloqueos para cruzar con los demás: antes de que participe, quien llegó tarde no le corta el bloque a nadie. */
private fun Member.lockedForAll(from: Long): List<LongRange> {
    val at = joinsAt(from)
    if (at <= from) return locked
    val own = locked.filter { it.last > at }.map { max(it.first, at)..it.last }
    val first = own.firstOrNull()?.takeIf { it.first == at } ?: return listOf(from..at) + own
    return listOf(from..first.last) + own.drop(1)
}

// ---------- Códigos QR ----------
// Texto plano y corto para que el QR se lea fácil de pantalla a pantalla.
//
// Sala:  D4|S|<código>|<grupo>|<desde>|<anfitrión>|<nombre del grupo>   la muestra quien arranca la juntada
// Mío:   D4|M|<código>|<miembro>                                        cada invitado al terminar
// Final: D4|F|<código>|<grupo>|<desde>|<hasta>|<miembro>~<miembro>…      el anfitrión al terminar
// Miembro: id,apodo,ganado,debe,bloqueos,llegada   bloqueos = "ini-fin;ini-fin" en minutos desde <desde> (vacío sin
// juntada); llegada = minutos desde <desde>, vacío si estuvo desde el principio

data class Member(val id: String, val name: String, val earned: Int, val debt: Int, val locked: List<LongRange> = emptyList(),
    /** Cuándo llegó, si fue tarde. 0: estuvo desde el principio. */
    val since: Long = 0)

sealed interface Code
/** Para sumarse a una juntada. `ronda`: id del grupo (el nombre del campo quedó de cuando había una sola ronda). */
data class Sala(val nonce: String, val ronda: String, val from: Long, val host: String, val group: String) : Code
data class Mine(val nonce: String, val member: Member) : Code
data class Final(val nonce: String, val ronda: String, val from: Long, val to: Long, val members: List<Member>) : Code

private const val V = "D4" // D4: quien llega tarde cuenta desde que llega; D3: el código del anfitrión solo arranca la juntada (D2: también saldaba; D1: pagaba solo el primer desbloqueo)

/** Un código de Off de otra versión: las reglas pueden ser otras, así que no se mezcla. */
fun otherVersion(s: String) = s.substringBefore("|").let { it != V && it.matches(Regex("D\\d+")) }

/** Lo que el apodo no puede tener para no romper el formato. */
fun cleanName(s: String) = s.replace(Regex("[|~,;\\-\\n]"), " ").trim().take(20)

private fun Member.encode(from: Long): String {
    val locks = locked.joinToString(";") { "${(it.first - from) / 60_000}-${(it.last - from) / 60_000}" }
    return listOf(id, cleanName(name), earned, debt, locks, if (since > 0) (since - from) / 60_000 else "").joinToString(",")
}

private fun member(s: String, from: Long): Member {
    val p = s.split(",")
    val locks = p[4].split(";").filter { it.isNotBlank() }.map {
        val (a, b) = it.split("-").map(String::toLong)
        from + a * 60_000..from + b * 60_000
    }
    return Member(p[0], p[1], p[2].toInt(), p[3].toInt(), locks, p.getOrNull(5)?.toLongOrNull()?.let { from + it * 60_000 } ?: 0)
}

fun encode(c: Code): String = when (c) {
    is Sala -> listOf(V, "S", c.nonce, c.ronda, c.from, cleanName(c.host), cleanName(c.group)).joinToString("|")
    is Mine -> listOf(V, "M", c.nonce, c.member.encode(0)).joinToString("|")
    is Final -> listOf(V, "F", c.nonce, c.ronda, c.from, c.to, c.members.joinToString("~") { it.encode(c.from) }).joinToString("|")
}

/** Null si no es un código de Off o está roto. */
fun decode(s: String): Code? = parse(s) { it == V }

/**
 * Una juntada guardada, aunque sea de otra versión: ya está saldada, es solo para mostrarla. D1 no: cobraba
 * distinto y daría otro resultado.
 */
fun decodeMeeting(s: String): Final? = parse(s) { it == V || it == "D2" || it == "D3" } as? Final

private fun parse(s: String, version: (String) -> Boolean): Code? = runCatching {
    val p = s.split("|")
    require(version(p[0]))
    when (p[1]) {
        "S" -> Sala(p[2], p[3], p[4].toLong(), p[5], p[6])
        "M" -> Mine(p[2], member(p[3], 0))
        "F" -> {
            val from = p[4].toLong()
            Final(p[2], p[3], from, p[5].toLong(), p[6].split("~").map { member(it, from) })
        }
        else -> null
    }
}.getOrNull()

/**
 * Meta del grupo en una juntada: tiempo con todos los celus bloqueados. Es un logro para mostrar: no cambia los puntos,
 * así que cada celu puede mostrarla sin ponerse de acuerdo con los demás.
 */
const val GROUP_GOAL_MS = 2 * 3_600_000L

/** Cuánto estuvieron todos bloqueados a la vez. */
fun togetherMs(f: Final): Long =
    if (f.from == 0L) 0 else allLocked(f.members.sortedBy { it.id }.map { it.lockedForAll(f.from) }, f.from, f.to).sumOf { it.last - it.first }

/** La figura de una juntada: no desbloqueó nunca y es quien más se llevó. Null si fue de a uno o todos desbloquearon. */
fun star(rows: List<Outcome>): Outcome? = rows.filter { it.fine == 0 }.maxByOrNull { it.delta }?.takeIf { rows.size > 1 }

/** Lo que le toca a cada uno al saldar: bonus de juntada, multa y su parte del pozo. */
data class Outcome(val id: String, val name: String, val bonus: Int, val fine: Int, val share: Int) {
    val delta get() = bonus - fine + share
}

/** Lo calcula cada celu con el mismo código final: todos llegan al mismo resultado. */
fun outcome(f: Final): List<Outcome> {
    val juntada = f.from > 0
    val all = f.members.sortedBy { it.id }.map { it.lockedForAll(f.from) }
    // Cada uno cobra los ratos con todos bloqueados desde que participa.
    val bonus = f.members.associate { it.id to if (juntada) togetherBonus(all, it.joinsAt(f.from), f.to) else 0 }
    // Los desbloqueos cuentan desde que el último bloquea (al arrancar todos tienen el celu en la mano).
    // Si nunca estuvieron todos bloqueados, nadie paga.
    val start = if (juntada) allLocked(all, f.from, f.to).firstOrNull()?.first else null
    val fines = if (start == null) emptyMap() else f.members.associate { m ->
        m.id to m.locked.count { it.last in max(start, m.joinsAt(f.from)) until f.to } * UNLOCK_FINE
    }
    val shares = settle(f.members.map { Summary(it.id, it.earned, it.debt + (fines[it.id] ?: 0)) })
    return f.members.sortedBy { it.id }.map {
        Outcome(it.id, it.name, bonus.getValue(it.id), fines[it.id] ?: 0, shares[it.id] ?: 0)
    }
}

// ---------- Encuentro sin terminar ----------

/** Encuentro en que mostré mi código pero no escaneé el final: lo que mandé, a quién y cuándo. */
data class Pending(val mine: Mine, val host: String, val at: Long)

fun encodePending(p: Pending) = listOf(p.at, cleanName(p.host), encode(p.mine)).joinToString("~")

/** Null si está roto. El apodo no puede tener «~» (lo saca cleanName) y el código Mío tampoco. */
fun decodePending(s: String): Pending? = runCatching {
    val (at, host, code) = s.split("~", limit = 3)
    Pending(decode(code) as Mine, host, at.toLong())
}.getOrNull()

/** Mis bloqueos de la juntada en bloques de 30 min: los completos valen 1 y el que se cortó, la parte que llegó. */
fun lockSegments(locked: List<LongRange>): List<Float> = locked.flatMap { r ->
    val len = r.last - r.first
    List((len / BLOCK_MS).toInt()) { 1f } + listOfNotNull((len % BLOCK_MS).toFloat().div(BLOCK_MS).takeIf { it > 0f })
}
