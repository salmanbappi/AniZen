package eu.kanade.tachiyomi.network

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

// ANZ -->
class NetworkHelperTest {

    private fun uniqueHost(): String = "${UUID.randomUUID()}.example.test"

    @Test
    fun `solveUaFor returns null for unknown host`() {
        assertNull(NetworkHelper.solveUaFor(uniqueHost()))
    }

    @Test
    fun `rememberSolveUa stores and updates non-blank user agent`() {
        val host = uniqueHost()

        NetworkHelper.rememberSolveUa(host, "Agent/1.0")
        assertEquals("Agent/1.0", NetworkHelper.solveUaFor(host))

        NetworkHelper.rememberSolveUa(host, "Agent/2.0")
        assertEquals("Agent/2.0", NetworkHelper.solveUaFor(host))
    }

    @Test
    fun `rememberSolveUa ignores null and blank values`() {
        val host = uniqueHost()

        NetworkHelper.rememberSolveUa(host, null)
        assertNull(NetworkHelper.solveUaFor(host))

        NetworkHelper.rememberSolveUa(host, "   ")
        assertNull(NetworkHelper.solveUaFor(host))

        NetworkHelper.rememberSolveUa(host, "Agent/1.0")
        NetworkHelper.rememberSolveUa(host, "")
        NetworkHelper.rememberSolveUa(host, null)
        assertEquals("Agent/1.0", NetworkHelper.solveUaFor(host))
    }
}
// ANZ <--
