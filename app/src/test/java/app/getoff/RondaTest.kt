package app.getoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RondaTest {
    private val min = 60_000L

    @Test fun potGoesToWhoEarnedInProportion() {
        val r = settle(listOf(Summary("a", 30, 0), Summary("b", 10, 20), Summary("c", 0, 0)))
        assertEquals(mapOf("a" to 15, "b" to 5, "c" to 0), r)
    }

    @Test fun roundingRestGoesToTopEarner() {
        val r = settle(listOf(Summary("a", 1, 0), Summary("b", 1, 0), Summary("c", 1, 10)))
        assertEquals(10, r.values.sum())
        assertEquals(mapOf("a" to 4, "b" to 3, "c" to 3), r)
    }

    @Test fun noEarnedOrNoDebtMeansNoSettlement() {
        assertEquals(emptyMap<String, Int>(), settle(listOf(Summary("a", 0, 10), Summary("b", 0, 0))))
        assertEquals(emptyMap<String, Int>(), settle(listOf(Summary("a", 10, 0))))
    }

    @Test fun togetherCountsOnlyWhenEveryoneIsLocked() {
        val a = listOf(0L..120 * min)
        val b = listOf(10 * min..50 * min, 60 * min..130 * min)
        // Juntos: 10–50 (40 min → 1 bloque) y 60–120 (60 min → 2 bloques).
        assertEquals(3, togetherBonus(listOf(a, b), 0, 200 * min))
    }

    private fun fines(to: Long, vararg locked: Pair<String, List<LongRange>>) =
        outcome(Final("n", "r", 1, to, locked.map { (id, l) -> Member(id, id, 0, 0, l) })).associate { it.id to it.fine / UNLOCK_FINE }

    @Test fun everyUnlockCountsFromWhenTheLastOneLocks() {
        val ana = "ana" to listOf(5 * min..40 * min) // bloqueó antes que todos y desbloquea a los 40
        val beto = "beto" to listOf(2 * min..4 * min, 10 * min..30 * min, 35 * min..50 * min) // lo de antes no cuenta; después, dos
        assertEquals(mapOf("ana" to 1, "beto" to 2), fines(100 * min, ana, beto))
        assertEquals(mapOf("ana" to 0, "beto" to 0), fines(20 * min, ana, beto)) // nadie desbloqueó todavía
        assertEquals(mapOf("ana" to 0, "beto" to 0), fines(100 * min, "ana" to listOf(0L..10 * min), "beto" to listOf(20 * min..30 * min)))
    }

    private val t0 = 1_700_000_040_000L / min * min
    private fun at(m: Int) = t0 + m * min
    private fun late(locked: List<LongRange>) = outcome(Final("n", "r", t0, at(180), listOf(
        Member("a", "Ana", 0, 0, listOf(t0..at(180))),
        Member("b", "Beto", 0, 0, listOf(t0..at(180))),
        Member("c", "Caro", 0, 0, locked, since = at(60)),
    ))).associateBy { it.id }

    @Test fun lateArrivalCountsFromArrival() {
        val o = late(listOf(at(62)..at(180)))
        assertEquals(blockPoints(listOf(t0..at(180))), o.getValue("a").bonus) // su llegada no les corta el bloque
        assertEquals(blockPoints(listOf(at(62)..at(180))), o.getValue("c").bonus)
        assertTrue(o.values.all { it.fine == 0 })
    }

    @Test fun lateArrivalPaysOnlyItsOwnUnlocksAfterArriving() {
        val o = late(listOf(at(62)..at(100), at(101)..at(180)))
        assertEquals(UNLOCK_FINE, o.getValue("c").fine)
        assertEquals(0, o.getValue("a").fine)
        assertTrue(o.getValue("a").bonus < blockPoints(listOf(t0..at(180)))) // ya adentro, sí corta
    }

    @Test fun lateArrivalThatNeverLocksBreaksTheBlocksAfterAGrace() {
        val o = late(emptyList())
        assertEquals(blockPoints(listOf(t0..at(65))), o.getValue("a").bonus)
        assertEquals(0, o.getValue("c").bonus)
    }

    @Test fun joiningAtTheStartIsNotLate() {
        assertEquals(t0, sinceFor(t0, at(10)))
        assertEquals(at(11), sinceFor(t0, at(11)))
    }

    @Test fun oldMeetingsStillShow() {
        val old = "D2|F|n|r|$t0|${at(60)}|a,Ana,3,1,0-60~b,Beto,0,0,0-60"
        assertNull(decode(old))
        assertEquals(listOf("Ana", "Beto"), decodeMeeting(old)?.members?.map { it.name })
        assertNull(decodeMeeting(old.replace("D2", "D1")))
    }

    @Test fun codesFromAnotherVersionAreRecognized() {
        assertNull(decode("D2|M|n1|a,Ana,3,1,"))
        assertTrue(otherVersion("D2|M|n1|a,Ana,3,1,"))
        assertFalse(otherVersion(encode(Mine("n1", Member("a", "Ana", 3, 1)))))
        assertFalse(otherVersion("https://otra.cosa"))
    }

    @Test fun codesRoundTrip() {
        val from = 1_700_000_000_000L
        val f = Final("n1", "r1", from, from + 120 * min, listOf(
            Member("a", "Ana", 30, 0, listOf(from..from + 60 * min)),
            Member("b", "Beto", 10, 20, emptyList(), since = from + 60 * min),
        ))
        assertEquals(f, decode(encode(f)))
        val sala = Sala("n1", "r1", from, "Ana", "Los del jueves")
        assertEquals(sala, decode(encode(sala)))
        assertEquals(Mine("n1", Member("a", "Ana Pérez", 3, 1)), decode(encode(Mine("n1", Member("a", "Ana|Pérez", 3, 1)))))
        assertNull(decode("https://otra.cosa"))
    }

    @Test fun outcomeChargesFineIntoThePot() {
        val f = Final("n", "r", 1, 121 * min, listOf(
            Member("a", "Ana", 10, 0, listOf(1L..121 * min)),
            Member("b", "Beto", 10, 0, listOf(1L..61 * min, 70 * min..100 * min)), // desbloquea dos veces
        ))
        val o = outcome(f).associateBy { it.id }
        assertEquals(3, o.getValue("a").bonus) // 60 min juntos, más 30 cuando Beto vuelve a bloquear
        assertEquals(10, o.getValue("b").fine)
        assertEquals(0, o.getValue("a").fine)
        assertEquals(10, o.values.sumOf { it.share }) // las multas se reparten entre todos, Beto incluido
    }

    @Test fun hostMemberMatchesFinalAfterNormalizing() {
        // Bloqueos con segundos, como salen de myMember: el código final los trunca al minuto.
        val raw = Member("a", "Ana", 3, 1, listOf(1_000_027_000L..1_000_500_500L))
        val me = normalized("n1", raw)
        val final = decode(encode(Final("n1", "g", 960_000_000L, 1_200_000_000L, listOf(me)))) as Final
        assertEquals(me, final.members.single())
    }

    @Test fun pendingRoundTrip() {
        val p = Pending(Mine("n1", Member("a", "Ana", 12, 3)), "Sofi", 1_700_000_000_000L)
        assertEquals(p, decodePending(encodePending(p)))
        assertEquals("So fi", decodePending(encodePending(p.copy(host = "So~fi")))?.host)
        assertNull(decodePending("roto"))
    }

    @Test fun segmentsFollowBlocksOfEachLock() {
        // 70 min bloqueado: dos bloques y un tercio del siguiente; 10 min: un tercio.
        assertEquals(listOf(1f, 1f, 1f / 3), lockSegments(listOf(0L..70 * min)))
        assertEquals(blockPoints(listOf(0L..70 * min)), lockSegments(listOf(0L..70 * min)).count { it >= 1f })
        assertEquals(emptyList<Float>(), lockSegments(emptyList()))
    }


    @Test fun groupGoalAddsUpLooseStretches() {
        fun f(vararg b: List<LongRange>) = Final("n", "r", t0, at(240), b.mapIndexed { i, l -> Member("$i", "$i", 0, 0, l) })
        val whole = listOf(at(0)..at(240))
        assertEquals(GROUP_GOAL_MS, togetherMs(f(whole, listOf(at(10)..at(130)))))
        assertEquals(119 * min, togetherMs(f(whole, listOf(at(10)..at(129)))))
        assertEquals(GROUP_GOAL_MS, togetherMs(f(whole, listOf(at(0)..at(45), at(60)..at(90), at(100)..at(145)))))
    }
}
