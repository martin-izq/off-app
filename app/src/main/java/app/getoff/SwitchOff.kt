package app.getoff

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId

// Switch off: juntarse y dejar el celu. Cada celu calcula lo suyo y lo cuenta a los demás cuando se cruzan.

const val MIN_PER_IRL_POINT = 10

/** El tramo más largo sin desbloquear, en minutos. */
fun bestStretchMin(locked: List<LongRange>) = ((locked.maxOfOrNull { it.last - it.first } ?: 0) / 60_000).toInt()

/** 1 punto IRL cada 10 min del tramo más largo. Sin tope. */
fun irlPoints(bestMin: Int) = bestMin / MIN_PER_IRL_POINT

/**
 * Alguien en un switch off, con sus totales ya sumado este: así, al cruzarse, los demás actualizan el ranking.
 * `bestMin` null: todavía no se sabe cómo le fue (se fue antes o no cerró cerca).
 */
data class Player(
    val id: String, val name: String, val bestMin: Int? = null,
    /** No es del grupo: suma en su total y en Tu ranking, no en el del grupo. */
    val guest: Boolean = false,
    val groupTotal: Int = 0, val groupMonth: Int = 0, val monthTotal: Int = 0,
) {
    val points get() = irlPoints(bestMin ?: 0)
}

/** Un switch off. `group` vacío: sin grupo. `to`: cuándo lo cerró este celu. */
data class SwitchOff(val id: String, val group: String, val groupName: String, val from: Long, val to: Long, val players: List<Player>) {
    /** Suma todo al mes en que empezó, aunque termine después de medianoche. */
    val month: YearMonth get() = monthOf(from)
}

fun monthOf(millis: Long): YearMonth = YearMonth.from(Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()))

// ---------- Rankings ----------

/** Qué ranking: el de un grupo desde siempre, el de un grupo en un mes o, sin grupo, Tu ranking de un mes. */
data class Scope(val group: String = "", val month: YearMonth? = null) {
    override fun toString() = "$group@${month ?: ""}"

    companion object {
        fun parse(s: String) = s.split("@").let { (g, m) -> Scope(g, m.ifEmpty { null }?.let(YearMonth::parse)) }
    }
}

data class Person(val name: String, val seen: Long)

data class Rank(val pos: Int, val id: String, val name: String, val points: Int, val seen: Long)

/**
 * Todo lo de IRL que guarda este celu: mis switch offs, los totales de los demás que me fueron llegando y a quién conozco.
 * Los totales solo crecen, así que al juntar dos versiones vale la más alta: da igual el orden o que lleguen repetidos.
 */
data class IrlBook(
    val log: List<SwitchOff> = emptyList(), // del más viejo al más nuevo
    val standings: Map<Scope, Map<String, Int>> = emptyMap(), // sin mí: lo mío sale del log
    val people: Map<String, Person> = emptyMap(),
) {
    /** Lo que gané yo, sumado de mis switch offs. */
    fun mine(scope: Scope, me: String): Int = log.sumOf { s ->
        val p = s.players.firstOrNull { it.id == me } ?: return@sumOf 0
        val counts = (scope.group.isEmpty() || (s.group == scope.group && !p.guest)) && (scope.month == null || s.month == scope.month)
        if (counts) p.points else 0
    }

    /** Lo que cuento de mí al cerrar `s`: cómo me fue y mis totales, con este adentro. */
    fun me(s: SwitchOff, me: String, name: String, bestMin: Int, guest: Boolean): Player {
        val p = Player(me, name, bestMin, guest)
        val with = copy(log = log.filter { it.id != s.id } + s.copy(players = listOf(p)))
        fun total(scope: Scope) = with.mine(scope, me)
        val inGroup = s.group.isNotEmpty() && !guest
        return p.copy(
            groupTotal = if (inGroup) total(Scope(s.group)) else 0,
            groupMonth = if (inGroup) total(Scope(s.group, s.month)) else 0,
            monthTotal = total(Scope(month = s.month)),
        )
    }

    /**
     * Anota un switch off en el que estuve, o suma lo que trae otra copia del mismo.
     * Lo mío lo dice solo este celu: lo que otro diga de mí se ignora si ya lo tengo.
     */
    fun add(s: SwitchOff, me: String): IrlBook {
        val old = log.firstOrNull { it.id == s.id }
        val players = mergePlayers(old?.players.orEmpty(), s.players, me)
        val merged = (old ?: s).copy(players = players)
        val others = s.players.filter { it.id != me && it.bestMin != null }
        val st = standings.toMutableMap()
        fun put(scope: Scope, p: Player, points: Int) {
            val row = st[scope].orEmpty()
            st[scope] = row + (p.id to maxOf(row[p.id] ?: 0, points))
        }
        others.forEach { p ->
            put(Scope(month = s.month), p, p.monthTotal)
            if (s.group.isNotEmpty() && !p.guest) {
                put(Scope(s.group), p, p.groupTotal)
                put(Scope(s.group, s.month), p, p.groupMonth)
            }
        }
        return IrlBook(
            if (old == null) (log + merged).sortedBy { it.from } else log.map { if (it.id == s.id) merged else it },
            st,
            s.players.filter { it.id != me }.fold(people) { acc, p ->
                val known = acc[p.id]
                // El nombre más nuevo gana, pero una copia vieja no pisa el de ahora.
                if (known != null && known.seen > s.to) acc else acc + (p.id to Person(p.name.ifEmpty { known?.name.orEmpty() }, s.to))
            },
        )
    }

    /** Del que más tiene al que menos; con los mismos puntos comparten puesto. */
    fun ranking(scope: Scope, me: String, myName: String): List<Rank> {
        val points = standings[scope].orEmpty().filterKeys { it != me } + (me to mine(scope, me))
        return points.map { (id, n) ->
            Rank(1 + points.values.count { it > n }, id, if (id == me) myName else people[id]?.name.orEmpty(), n, people[id]?.seen ?: 0)
        }.filter { scope.month == null || it.points > 0 } // en un mes, solo quien sumó
            .sortedWith(compareBy({ it.pos }, { it.name.lowercase() }))
    }

    /** Alguien que conocí por QR. Con `group`, entra al ranking de ese grupo, por ahora sin puntos. */
    fun know(id: String, name: String, now: Long, group: String = ""): IrlBook = copy(
        people = people + (id to Person(name.ifEmpty { people[id]?.name.orEmpty() }, now)),
        standings = if (group.isEmpty()) standings else standings + (Scope(group) to (mapOf(id to 0) + standings[Scope(group)].orEmpty())),
    )

    /** Los meses en que hubo algo, del más viejo al más nuevo. */
    fun months(): List<YearMonth> = (log.map { it.month } + standings.filterValues { v -> v.values.any { it > 0 } }.keys.filter { it.group.isEmpty() }.mapNotNull { it.month })
        .distinct().sorted()

    /** Salir de un grupo borra su ranking. Mis switch offs quedan: siguen contando en Tu ranking. */
    fun leave(group: String) = copy(standings = standings.filterKeys { it.group != group })
}

internal fun mergePlayers(a: List<Player>, b: List<Player>, me: String): List<Player> =
    (a + b).groupBy { it.id }.map { (id, v) ->
        val known = v.filter { it.bestMin != null }
        when {
            known.isEmpty() -> v.first()
            id == me -> known.first()
            else -> known.maxBy { it.monthTotal }
        }
    }

/** Resultado: del tramo más largo al más corto; al final, quienes faltan. */
fun SwitchOff.result() = players.sortedWith(compareByDescending<Player> { it.bestMin ?: -1 }.thenBy { it.name.lowercase() })

/**
 * Conversión de los datos de las juntadas con pozo: quiénes son de cada grupo y a quién conozco, todos con 0 puntos.
 * El pozo y las multas no pasan; los puntos ya ganados quedan en el total.
 */
fun bookFrom(meetings: Map<String, List<SwitchOff>>, me: String): IrlBook {
    val members = meetings.mapValues { (_, l) -> l.flatMap { it.players }.map { it.id }.filter { it != me }.distinct() }
    val people = meetings.values.flatten().sortedBy { it.to }.flatMap { f -> f.players.map { it.id to Person(it.name, f.to) } }
    return IrlBook(
        standings = members.filterValues { it.isNotEmpty() }.map { (g, ids) -> Scope(g) to ids.associateWith { 0 } }.toMap(),
        people = people.toMap() - me,
    )
}

// ---------- Códigos ----------
// Texto plano y corto, para que el QR se lea fácil. D4 y anteriores eran los de la juntada con pozo: una app de esas
// reconoce a estos como de otra versión y pide actualizar.
//
// Grupo:  D5|G|<grupo>|<nombre>|<quién invita: id>|<nombre>                                 para entrar a un grupo
// Entrar: D5|S|<switch off>|<grupo>|<nombre>|<desde>|<id>|<nombre>|<1 si entra de visita>    para sumarse a un switch off
// Cierre: D5|R|<switch off>|<grupo>|<nombre>|<desde>|<hasta>|<jugador>~<jugador>…            lo que se sabe de cada uno
// Jugador: id,nombre,minutos,visita,total del grupo,mes del grupo,mes    minutos vacío: no se sabe
// El Cierre lleva también lo que me contaron: si alguien junta los de todos, a los demás les alcanza con el suyo.

sealed interface SoCode
data class GroupCode(val group: Group, val from: String, val name: String) : SoCode
data class JoinCode(val id: String, val group: Group?, val from: Long, val by: String, val name: String, val guest: Boolean) : SoCode
data class CloseCode(val s: SwitchOff) : SoCode

private const val SO = "D5"

/** Un código de Off de otra versión: las reglas pueden ser otras, así que no se mezcla. */
fun otherVersion(s: String) = s.substringBefore("|").let { it != SO && it.matches(Regex("D\\d+")) }

/** Lo que un nombre no puede tener para no romper el formato. */
fun cleanName(s: String) = s.replace(Regex("[|~,;\\-\\n]"), " ").trim().take(20)

private fun Player.encode() =
    listOf(id, cleanName(name), bestMin ?: "", if (guest) 1 else 0, groupTotal, groupMonth, monthTotal).joinToString(",")

private fun player(s: String): Player = s.split(",").let { p ->
    require(p.size == 7 && p[0].isNotEmpty())
    val n = p.drop(4).map(String::toInt)
    val min = p[2].ifEmpty { null }?.toInt()
    require((n + listOfNotNull(min)).all { it >= 0 })
    Player(p[0], p[1], min, p[3] == "1", n[0], n[1], n[2])
}

fun encode(c: SoCode): String = when (c) {
    is GroupCode -> listOf(SO, "G", c.group.id, cleanName(c.group.name), c.from, cleanName(c.name))
    is JoinCode -> listOf(SO, "S", c.id, c.group?.id.orEmpty(), cleanName(c.group?.name.orEmpty()), c.from, c.by, cleanName(c.name), if (c.guest) 1 else 0)
    is CloseCode -> c.s.run { listOf(SO, "R", id, group, cleanName(groupName), from, to, players.joinToString("~") { it.encode() }) }
}.joinToString("|")

/** Null si no es un código de switch off o está roto. Viene de otro celu: no se confía en el formato. */
fun decodeSo(s: String): SoCode? = runCatching {
    val p = s.split("|")
    require(p[0] == SO && p[2].isNotEmpty())
    when (p[1]) {
        "G" -> GroupCode(Group(p[2], p[3]), p[4], p[5])
        "S" -> JoinCode(p[2], if (p[3].isEmpty()) null else Group(p[3], p[4]), p[5].toLong(), p[6], p[7], p[8] == "1")
        "R" -> CloseCode(SwitchOff(p[2], p[3], p[4], p[5].toLong(), p[6].toLong(), p[7].split("~").map(::player)).also { require(it.to >= it.from) })
        else -> null
    }
}.getOrNull()

// ---------- Guardado ----------
// Un renglón por dato: «s <cierre>», «r <ranking>;<id>;<puntos>», «p <id>;<visto>;<nombre>».

fun IrlBook.encode(): String = (
    log.map { "s ${encode(CloseCode(it))}" } +
        standings.flatMap { (k, v) -> v.map { (id, n) -> "r $k;$id;$n" } } +
        people.map { (id, p) -> "p $id;${p.seen};${cleanName(p.name)}" }
    ).joinToString("\n")

/** Un renglón roto se saltea: no se pierde el resto. */
fun decodeBook(s: String): IrlBook {
    val log = mutableListOf<SwitchOff>()
    val st = mutableMapOf<Scope, Map<String, Int>>()
    val people = mutableMapOf<String, Person>()
    s.lines().filter { it.length > 2 }.forEach { line ->
        val v = line.drop(2)
        runCatching {
            when (line[0]) {
                's' -> (decodeSo(v) as? CloseCode)?.let { log += it.s }
                'r' -> v.split(";").let { (k, id, n) -> Scope.parse(k).let { st[it] = st[it].orEmpty() + (id to n.toInt()) } }
                'p' -> v.split(";", limit = 3).let { (id, seen, name) -> people[id] = Person(name, seen.toLong()) }
            }
        }
    }
    return IrlBook(log, st, people)
}

/** El switch off en curso. `since`: desde cuándo estoy, si llegué tarde. `players`: quiénes están, sin mí. */
data class Active(val id: String, val group: Group?, val from: Long, val since: Long, val guest: Boolean, val players: List<Player>) {
    /** Como si se cerrara en `to`: conmigo y con lo que ya se sabe de los demás. */
    fun closed(to: Long, me: Player) = SwitchOff(id, group?.id.orEmpty(), group?.name.orEmpty(), from, to, listOf(me) + players.filter { it.id != me.id })
}

fun Active.encode() = "$since;${if (guest) 1 else 0};" + encode(CloseCode(SwitchOff(id, group?.id.orEmpty(), group?.name.orEmpty(), from, from, players.ifEmpty { listOf(Player("-", "")) })))

fun decodeActive(s: String): Active? = runCatching {
    val (since, guest, code) = s.split(";", limit = 3)
    val c = (decodeSo(code) as CloseCode).s
    Active(c.id, if (c.group.isEmpty()) null else Group(c.group, c.groupName), c.from, since.toLong(), guest == "1", c.players.filter { it.id != "-" })
}.getOrNull()

// ---------- Juntadas de antes ----------
// Las que se guardaron con el pozo (D2 a D4): solo se leen, para saber quiénes son de cada grupo y para «Tu año off».
// D2|F|<código>|<grupo>|<desde>|<hasta>|<id>,<nombre>,…~<id>,<nombre>,…

fun decodeMeeting(s: String): SwitchOff? = runCatching {
    val p = s.split("|")
    require(p[0] in setOf("D2", "D3", "D4") && p[1] == "F")
    SwitchOff(p[2], p[3], "", p[4].toLong(), p[5].toLong(), p[6].split("~").map { m -> m.split(",").let { Player(it[0], it[1]) } })
}.getOrNull()
