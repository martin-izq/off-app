package app.getoff

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class AirTest {
    private val ana = "aaaaaaa1"
    private val leo = "ffffffff" // el bit más alto prendido: un Int negativo
    private val caro = "ccccccc3"
    private val g = Group("12345678", "Amigos")
    private val now = ZonedDateTime.of(2026, 12, 23, 21, 0, 0, 0, ZoneId.systemDefault()).toInstant().toEpochMilli()
    private val month = monthOf(now)

    /** Lo que escucha otro celu: todo pasa por los 16 bytes del anuncio. */
    private fun heard(id: String, vararg says: List<Msg>) = says.toList().flatten().fold(Peer(id)) { p, m -> p.hear(msg(m.toUuid())!!) }

    @Test fun messagesRoundTrip() {
        listOf(
            Stand(leo, 0xFFFFFF, 12, 65_535, 40_000, 0), InSession(ana, leo, 0x800001, 65_535, true, false), InSession(ana, caro, 0, 0, false, true),
            With(ana, 255, leo, true), Done(ana, 200, 40_000, true, 1, 2, 3), Declined(leo, ana),
        ).forEach { assertEquals(it, msg(it.toUuid())) }
        assertNull(msg(UUID.randomUUID().let { UUID(it.mostSignificantBits and 0xFFFFFFFFFFFFL, it.leastSignificantBits) }))
        assertNull(msg(UUID(0x0FF5L shl 48, 0)))
        assertEquals(0, groupTag(""))
    }

    @Test fun namesArriveWholeAndInAnyOrder() {
        listOf("Ana", "Martín", "Ñandú de la Pradera", "").forEach { n ->
            assertEquals(cleanName(n), heard(ana, nameParts(ana, n).shuffled()).name)
        }
        val half = heard(ana, nameParts(ana, "Maximiliano").take(1))
        assertEquals("a medias no se muestra", "", half.name)
        assertEquals("Eva", nameParts(ana, "Eva").fold(heard(ana, nameParts(ana, "Maximiliano")), Peer::hear).name)
    }

    @Test fun startTimeTravelsInTwoBytes() {
        val low = { t: Long -> (t / 60_000).toInt() and 0xFFFF }
        listOf(0L, 90L, 3000L).forEach { m -> assertEquals(now - m * 60_000, fromMinutes(low(now - m * 60_000), now)) }
        assertEquals("reloj del otro adelantado", now, fromMinutes(low(now + 5 * 60_000), now))
    }

    @Test fun meetingSomeoneUpdatesTheRankings() {
        val hers = IrlBook().let { b -> SwitchOff("s", g.id, g.name, now, now, emptyList()).let { s -> b.add(s.copy(players = listOf(b.me(s, ana, "Ana", 120, false))), ana) } }
        val peer = heard(ana, stands(hers, ana, listOf(g), month), nameParts(ana, "Ana"))
        val mine = IrlBook().meet(listOf(peer), leo, listOf(g), now)
        assertEquals(listOf("Ana" to 12, "Leo" to 0), mine.ranking(Scope(g.id), leo, "Leo").map { it.name to it.points })
        assertEquals(12, mine.ranking(Scope(month = month), leo, "Leo").first().points)
        assertSame("sin novedades no se escribe", mine, mine.meet(listOf(peer), leo, listOf(g), now + 1000))
        assertEquals("quien no comparte grupo no entra", IrlBook(), IrlBook().meet(listOf(peer), leo, emptyList(), now))
        val old = heard(ana, listOf(Stand(ana, groupTag(g.id), 11, 20, 20, 20)), nameParts(ana, "Ana"))
        assertEquals("el mes de un reloj atrasado no se mezcla", 12, mine.meet(listOf(old), leo, listOf(g), now).standings.getValue(Scope(month = month))[ana])
    }

    @Test fun onlyMyPeopleGetOffered() {
        val s = Active("51111111", g, now, now, false, listOf(Player(leo, "Leo")))
        val host = heard(ana, listOf(s.announce(ana)), nameParts(ana, "Ana"), s.players.map { With(ana, sid8(s.id), it.id, it.guest) })
        val o = offer(listOf(host), caro, listOf(g), mapOf(leo to Person("Leo", 0)), emptySet(), now + 60_000)!!
        assertEquals(s.id to now, o.id to o.from)
        assertEquals(setOf("Ana", "Leo"), o.players.map { it.name }.toSet())
        assertNull("de otro grupo: con QR", offer(listOf(host), caro, emptyList(), mapOf(ana to Person("Ana", 0)), emptySet(), now))
        assertNull("ya dijo que no", offer(listOf(host), caro, listOf(g), emptyMap(), setOf(s.id), now))
        val solo = heard(ana, listOf(s.copy(group = null).announce(ana)))
        assertNull("sin grupo y sin conocerse", offer(listOf(solo), caro, listOf(g), emptyMap(), emptySet(), now))
        assertEquals("con el celu bloqueado alcanza un anuncio", "Ana", offer(listOf(solo), caro, emptyList(), mapOf(ana to Person("Ana", 0)), emptySet(), now)!!.players.single().name)
        assertNull("ya está cerrando", offer(listOf(heard(ana, listOf(s.announce(ana, closing = true)))), caro, listOf(g), emptyMap(), emptySet(), now))
    }

    @Test fun aWholeSwitchOffBetweenThreePhones() {
        val id = "51111111"
        val ids = listOf(ana, leo, caro)
        val names = mapOf(ana to "Ana", leo to "Leo", caro to "Caro")
        // Ana arranca con Leo; Caro dice que no y después entra de visita con el QR.
        val a0 = Active(id, g, now, now, false, listOf(Player(leo, "Leo"), Player(caro, "Caro")))
        val no = heard(caro, stands(IrlBook(), caro, emptyList(), month), listOf(Declined(caro, id)))
        assertEquals(listOf("Leo"), a0.hear(listOf(no), ana, emptyMap()).players.map { it.name })
        val actives = mapOf(ana to a0.hear(listOf(no), ana, emptyMap()), leo to Active(id, g, now, now, false, listOf(Player(ana, "Ana"))),
            caro to Active(id, g, now, now, true, listOf(Player(ana, "Ana"))))
        val best = mapOf(ana to 150, leo to 100, caro to 60)
        val end = now + 180 * 60_000
        val mine = ids.associateWith { i -> actives.getValue(i).let { a -> IrlBook().me(a.closed(end, Player(i, "")), i, names.getValue(i), best.getValue(i), a.guest) } }
        val air = ids.map { i -> heard(i, listOf(actives.getValue(i).announce(i, closing = true), done(i, id, mine.getValue(i))), nameParts(i, names.getValue(i))) }
        val books = ids.map { i -> IrlBook().add(actives.getValue(i).hear(air, i, emptyMap()).closed(end, mine.getValue(i)), i) }
        books.forEach { b -> assertEquals(listOf("Ana" to 15, "Leo" to 10, "Caro" to 6), b.log.single().result().map { it.name to it.points }) }
        books.zip(ids).take(2).forEach { (b, i) -> assertEquals(listOf(15, 10), b.ranking(Scope(g.id), i, "").map { it.points }) }
        books.zip(ids).forEach { (b, i) -> assertEquals(listOf(15, 10, 6), b.ranking(Scope(month = month), i, "").map { it.points }) }
        // Ana cerró sin esperar: lo de los demás llega después, una sola vez.
        val early = IrlBook().add(actives.getValue(ana).closed(end, mine.getValue(ana)), ana).late(air, ana)
        assertEquals(books[0].log.single().result().map { it.points }, early.log.single().result().map { it.points })
        assertSame(early, early.late(air, ana))
    }
}
