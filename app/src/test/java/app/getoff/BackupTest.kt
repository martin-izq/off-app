package app.getoff

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BackupTest {
    private val day = LocalDate.of(2026, 12, 24)
    private val data = mapOf<String, Any>(
        "my_id" to "3b68465d", "onboarded" to true, "goal" to 12, "frozen" to setOf("2026-12-01", "a,b\\c"), "nada" to emptySet<String>(),
        "groups" to "c0ffee01;Los \\n del\tasado\nd2;Fútbol, 5", "vacío" to "",
    )

    @Test fun everythingComesBack() {
        assertEquals(day to data, decodeBackup(encodeBackup(day, data)))
        assertEquals("un editor de Windows le cambia los saltos", day to data, decodeBackup(encodeBackup(day, data).replace("\n", "\r\n")))
    }

    @Test fun otherFilesAreRejected() {
        val ok = encodeBackup(day, data)
        listOf("", "hola", ok.replace("backup 1", "backup 2"), ok.replace("i\tgoal\t12", "i\tgoal\tx"), ok + "s\tcortado").forEach { assertNull(decodeBackup(it)) }
    }

    @Test fun theDayOfTheMoveKeepsTheBetterPhone() {
        fun d(blocks: Int, closed: Boolean = false) = Day(day, blocks, 0, 0, 10, 0, 0, closed)
        assertEquals(d(8, closed = true), keepRestored(d(8), d(3, closed = true)))
        assertEquals(d(9), keepRestored(d(8), d(9)))
        assertEquals("sin restaurar manda lo nuevo", d(3), keepRestored(null, d(3)))
        assertEquals("otro día no cambia", d(3), keepRestored(d(8).copy(date = day.minusDays(1)), d(3)))
        assertEquals("una sesión de después no se pierde", 12, keepRestored(d(8), d(3).copy(sessionBonus = 4)).total)
    }

    @Test fun cardsNeverLeaveMeOut() {
        val rows = (1..20).map { CardRow(it, "p$it", 20 - it, "", it == 17) }
        assertEquals(listOf(1, 2, 3, 17), rows.shown(4).map { it.pos })
        assertEquals(20, rows.shown(20).size)
        assertEquals(listOf(1, 2), rows.map { it.copy(me = false) }.shown(2).map { it.pos })
    }
}
