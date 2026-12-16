package app.getoff

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NearTest {
    private val token = byteArrayOf(1, 2, 3)

    @Test fun `la prueba depende del codigo, del rol y de la conexion`() {
        val p = nearProof("n1", token, host = true)
        assertEquals(p, nearProof("n1", token, host = true))
        assertNotEquals(p, nearProof("n2", token, host = true))
        assertNotEquals(p, nearProof("n1", token, host = false))
        assertNotEquals(p, nearProof("n1", byteArrayOf(1, 2, 4), host = true))
    }

    @Test fun `el anuncio no muestra el codigo`() {
        assertEquals(nearTag("abcd1234"), nearTag("abcd1234"))
        assertNotEquals(nearTag("abcd1234"), nearTag("abcd1235"))
        assertFalse(nearTag("abcd1234").contains("abcd1234"))
    }

    @Test fun `cada uno reconoce solo lo suyo`() {
        val open = nearName("n1", "g1", closing = false)
        assertTrue(open.startsWith(nearTag("n1")))
        assertEquals("g1", nearGroup(open, setOf("g0", "g1"), emptySet(), closing = false))
        assertNull(nearGroup(open, setOf("g2"), emptySet(), closing = false))
        assertNull(nearGroup(open, setOf("g1"), setOf(nearTag("n1")), closing = false)) // ya la canceló o terminó
        val closing = nearName("n1", "g1", closing = true)
        assertNull(nearGroup(closing, setOf("g1"), emptySet(), closing = false)) // al cerrar no entra cualquiera
        assertEquals("g1", nearGroup(closing, setOf("g1"), emptySet(), closing = true))
    }
}
