package app.getoff

import java.time.YearMonth
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SwitchOffTest {
    private val min = 60_000L
    private fun at(month: Int, day: Int, h: Int = 21) = ZonedDateTime.of(2026, month, day, h, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val dec = YearMonth.of(2026, 12)

    /** Cierra un switch off en el celu de `me`, con lo que los demás cuentan de sí. */
    private fun IrlBook.play(id: String, group: String, from: Long, best: Int, others: List<Player> = emptyList(), guest: Boolean = false, me: String = "me"): IrlBook {
        val s = SwitchOff(id, group, group, from, from + 180 * min, emptyList())
        return add(s.copy(players = others + me(s, me, me, best, guest)), me)
    }

    @Test fun onePointEveryTenMinutesOfTheLongestStretch() {
        assertEquals(100, bestStretchMin(listOf(0..47 * min, 50 * min..150 * min)))
        assertEquals(0, bestStretchMin(emptyList()))
        assertEquals(listOf(0, 1, 10, 60), listOf(9, 19, 100, 600).map(::irlPoints))
    }

    @Test fun groupPointsStayInTheirGroup() {
        val b = IrlBook().play("a", "g1", at(12, 5), 100).play("b", "g2", at(12, 6), 50).play("c", "", at(12, 7), 30)
            .play("d", "g1", at(11, 7), 20).play("e", "g3", at(12, 8), 40, guest = true)
        assertEquals(12, b.mine(Scope("g1"), "me"))
        assertEquals(10, b.mine(Scope("g1", dec), "me"))
        assertEquals(5, b.mine(Scope("g2"), "me"))
        assertEquals("de visita no suma en el grupo", 0, b.mine(Scope("g3"), "me"))
        assertEquals("sin grupo y de visita suman en Tu ranking", 10 + 5 + 3 + 4, b.mine(Scope(month = dec), "me"))
    }

    @Test fun countsInTheMonthItStarted() {
        val b = IrlBook().play("a", "g", at(11, 30, 23), 60)
        assertEquals(6, b.mine(Scope(month = YearMonth.of(2026, 11)), "me"))
        assertEquals(0, b.mine(Scope(month = dec), "me"))
    }

    @Test fun twoPhonesReachTheSameRanking() {
        // Ana ya venía con puntos de un switch off en el que yo no estuve.
        val ana0 = IrlBook().play("x", "g", at(12, 1), 80, me = "ana")
        val s = SwitchOff("s", "g", "g", at(12, 5), at(12, 5) + 200 * min, emptyList())
        val ana = ana0.me(s, "ana", "Ana", 120, false)
        val me = IrlBook().me(s, "me", "Yo", 100, false)
        val full = s.copy(players = listOf(ana, me))
        val mine = IrlBook().add(full, "me").ranking(Scope("g"), "me", "Yo")
        val hers = ana0.add(full, "ana").ranking(Scope("g"), "ana", "Ana")
        assertEquals(listOf("Ana" to 20, "Yo" to 10), mine.map { it.name to it.points })
        assertEquals(mine.map { Triple(it.pos, it.name, it.points) }, hers.map { Triple(it.pos, it.name, it.points) })
    }

    @Test fun repeatedOrLateCopiesDoNotCountTwice() {
        val s = SwitchOff("s", "g", "g", at(12, 5), at(12, 5) + 100 * min, emptyList())
        val me = IrlBook().me(s, "me", "Yo", 60, false)
        val sofi = Player("sofi", "Sofi")
        val b = IrlBook().add(s.copy(players = listOf(me, sofi)), "me")
        assertNull(b.log.single().players.first { it.id == "sofi" }.bestMin)
        assertEquals("sin datos no entra al ranking", listOf("me"), b.ranking(Scope("g"), "me", "Yo").map { it.id })
        // Después me cruzo con Sofi: llega lo suyo, y lo que diga de mí no cambia lo mío.
        val late = s.copy(players = listOf(Player("me", "x", 999, false, 99, 99, 99), Player("sofi", "Sofi", 30, false, 3, 3, 3)))
        val c = b.add(late, "me")
        assertEquals(1, c.log.size)
        assertEquals(6, c.mine(Scope("g"), "me"))
        assertEquals(listOf("me" to 6, "sofi" to 3), c.ranking(Scope("g"), "me", "Yo").map { it.id to it.points })
        assertEquals(c, c.add(late, "me"))
        assertEquals(listOf("me", "sofi"), c.log.single().result().map { it.id })
    }

    @Test fun anOlderCopyNeverLowersATotal() {
        fun s(id: String, day: Int, total: Int) = SwitchOff(id, "g", "g", at(12, day), at(12, day), listOf(Player("ana", "Ana", 60, false, total, total, total)))
        val b = IrlBook().add(s("b", 9, 20), "me").add(s("a", 2, 6), "me")
        assertEquals(20, b.standings.getValue(Scope("g"))["ana"])
        assertEquals(listOf("a", "b"), b.log.map { it.id })
    }

    @Test fun sharedPositionsAndMonthsWithoutZeros() {
        val st = mapOf("a" to 10, "b" to 10, "c" to 4, "z" to 0)
        val b = IrlBook(standings = mapOf(Scope("g") to st, Scope("g", dec) to st), people = st.keys.associateWith { Person(it, 0) })
        assertEquals(listOf(1, 1, 3, 4, 4), b.ranking(Scope("g"), "me", "Yo").map { it.pos })
        assertEquals(listOf("a", "b", "c"), b.ranking(Scope("g", dec), "me", "Yo").map { it.id })
    }

    @Test fun visitorsStayOutOfTheGroupRanking() {
        val b = IrlBook().play("a", "g", at(12, 5), 60, listOf(Player("caro", "Caro", 60, true, 0, 0, 19)))
        assertEquals(listOf("me"), b.ranking(Scope("g"), "me", "Yo").map { it.id })
        assertEquals(listOf("caro" to 19, "me" to 6), b.ranking(Scope(month = dec), "me", "Yo").map { it.id to it.points })
    }

    @Test fun leavingAGroupKeepsMyPoints() {
        val b = IrlBook().play("a", "g", at(12, 5), 60, listOf(Player("ana", "Ana", 60, false, 6, 6, 6))).leave("g")
        assertEquals(setOf(Scope(month = dec)), b.standings.keys)
        assertEquals(6, b.mine(Scope(month = dec), "me"))
    }

    @Test fun oldMeetingsBecomePeopleWithoutPoints() {
        val f = decodeMeeting("D4|F|n|g|${at(10, 1)}|${at(10, 2)}|me,Yo,5,9,0-30;40-60,~ana,Ana,30,0,,12")!!
        val b = bookFrom(mapOf("g" to listOf(f), "h" to emptyList()), "me")
        assertEquals(mapOf(Scope("g") to mapOf("ana" to 0)), b.standings)
        assertEquals(mapOf("ana" to Person("Ana", at(10, 2))), b.people)
        assertEquals(0, b.mine(Scope("g"), "me"))
    }

    @Test fun codesRoundTrip() {
        val s = SwitchOff("s", "g", "Amigos", 1000, 2000, listOf(Player("me", "Yo", 100, false, 1, 2, 3), Player("caro", "Caro", null, true)))
        listOf(
            GroupCode(Group("g", "Amigos"), "me", "Yo"), JoinCode("s", Group("g", "Amigos"), 1000, "me", "Yo", true),
            JoinCode("s", null, 1000, "me", "Yo", false), CloseCode(s), CloseCode(s.copy(group = "", groupName = "")),
        ).forEach { assertEquals(it, decodeSo(encode(it))) }
        val bad = listOf("", "hola", "D4|S|a|b|1|c|d", "D5|G|", "D5|S||g|n|1|a|b|0", "D5|R|s|g|n|1|2|", "D5|R|s|g|n|9|2|a,A,1,0,1,1,1", "D5|R|s|g|n|1|2|a,A,-5,0,1,1,1", "D5|X|s")
        bad.forEach { assertNull(it, decodeSo(it)) }
        assertEquals(listOf(true, false, false), listOf("D4|S|a", encode(CloseCode(s)), "hola").map(::otherVersion))
        assertNull("D1 cobraba distinto", decodeMeeting("D1|F|n|g|1|2|me,Yo,5,9,"))
    }

    @Test fun namesCannotBreakTheFormat() {
        val s = SwitchOff("s", "g", "A|m~i", 1, 2, listOf(Player("me", "Y,o;~|\nx", 10, false, 1, 1, 1)))
        val r = (decodeSo(encode(CloseCode(s))) as CloseCode).s
        assertEquals("A m i", r.groupName)
        assertEquals(10, r.players.single().bestMin)
    }

    @Test fun bookAndActiveSurviveSaving() {
        val b = IrlBook().play("a", "g", at(12, 5), 60, listOf(Player("ana", "Ana", 70, false, 7, 7, 7), Player("sofi", "Sofi")))
        assertEquals(b, decodeBook(b.encode()))
        assertEquals("un renglón roto no pierde el resto", b, decodeBook("s roto\nr x\n" + b.encode() + "\np ;"))
        assertEquals(IrlBook(), decodeBook(""))
        listOf(
            Active("s", Group("g", "Amigos"), 1000, 5000, true, listOf(Player("ana", "Ana"))),
            Active("s", null, 1000, 1000, false, emptyList()),
        ).forEach { assertEquals(it, decodeActive(it.encode())) }
        assertNull(decodeActive("x"))
    }
}
