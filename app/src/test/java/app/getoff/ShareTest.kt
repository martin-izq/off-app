package app.getoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class ShareTest {
    @Test
    fun inviteRoundTrip() {
        val i = Invite(Group("a1b2c3d4", "Los del & asado = 1"), "Juli")
        // Play le pasa a la app el referrer ya decodificado una vez: los valores siguen codificados.
        assertEquals(i, parseInvite("g=a1b2c3d4&n=Los+del+%26+asado+%3D+1&h=Juli"))
    }

    @Test
    fun commonInstallIsNotAnInvite() {
        assertNull(parseInvite("utm_source=google-play&utm_medium=organic"))
        assertNull(parseInvite("g=../../x&n=a"))
    }

    @Test
    fun wrappedOnlyAroundNewYear() {
        assertEquals(2026, wrappedYear(LocalDate.of(2026, 12, 1)))
        assertEquals(2026, wrappedYear(LocalDate.of(2027, 1, 15)))
        assertNull(wrappedYear(LocalDate.of(2027, 1, 16)))
        assertNull(wrappedYear(LocalDate.of(2026, 11, 30)))
    }

    @Test
    fun wrappedCountsTheYear() {
        val d0 = LocalDate.of(2026, 10, 5) // lunes
        // Seis semanas: los domingos 12 bloques, el resto 4. Un día de 2025 no cuenta.
        val days = listOf(Day(LocalDate.of(2025, 12, 31), 20, 0, 0, 10, 0, 0, true)) + (0L until 42L).map { i ->
            val date = d0.plusDays(i)
            Day(date, if (date.dayOfWeek == java.time.DayOfWeek.SUNDAY) 12 else 4, 0, 0, 10, if (i in 10L..14L) 2 else 0, 0, true, steps = 1000)
        }
        val t0 = java.time.LocalDateTime.of(2026, 11, 1, 20, 0).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun f(vararg ids: String, unlocked: String? = null) = Final("n", "r", t0, t0 + 3_600_000, ids.map { id ->
            Member(id, id.uppercase(), 10, 0, if (id == unlocked) listOf(t0..t0 + 600_000, t0 + 900_000..t0 + 3_600_000) else listOf(t0..t0 + 3_600_000))
        })
        val w = wrapped(days, emptySet(), emptyList(), listOf(f("me", "caro"), f("me", "caro", "juli", unlocked = "juli"), f("juli", "tomi")), "me", 2026)!!
        assertEquals(LocalDate.of(2026, 10, 5), w.since)
        assertEquals((6 * 12 + 36 * 4) * 30, w.lockedMin)
        assertEquals(java.time.DayOfWeek.SUNDAY, w.bestWeekday?.first)
        assertEquals(360, w.bestWeekday?.second)
        assertEquals(5, w.bestStreak)
        assertEquals(42_000, w.steps)
        assertEquals(2, w.hangouts) // la de juli y tomi no fue mía
        assertEquals("CARO" to 2, w.friend)
        assertNull(wrapped(days, emptySet(), emptyList(), emptyList(), "me", 2024))
    }
}
