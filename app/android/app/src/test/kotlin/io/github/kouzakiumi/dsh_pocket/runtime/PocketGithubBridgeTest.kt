package io.github.kouzakiumi.dsh_pocket.runtime

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PocketGithubBridgeTest {
    private val clients = mutableListOf<PocketGithubRequest>()
    private var closed = 0
    private val bridge = PocketGithubBridge(10490) {
        clients += it
        AutoCloseable { closed++ }
    }

    private fun invoke(request: String = "gh-v1\n", index: Int = clients.lastIndex): String {
        val out = ByteArrayOutputStream()
        clients[index](10490, request.byteInputStream(), out)
        return out.toString("US-ASCII")
    }

    @Test fun restoreWaitsForNormalRunAndStopsExistingConnections() {
        assertTrue(bridge.setAccount("sample"))
        bridge.setRun(null)
        assertTrue(clients.isEmpty())
        bridge.setRun(1)
        bridge.setRun(1)
        assertEquals(1, clients.size)
        assertEquals("sample\n", invoke())
        bridge.setRun(null)
        assertEquals(1, closed)
        assertEquals("", invoke())
        bridge.setRun(3)
        assertEquals("", invoke(index = 0))
        assertEquals("sample\n", invoke())
    }

    @Test fun foreignUidRejectedBeforeReadingAndOnlyExactHeaderAccepted() {
        bridge.setRun(1)
        assertTrue(bridge.setAccount("sample"))
        val input = "gh-v1\n".byteInputStream()
        val out = ByteArrayOutputStream()
        clients.single()(2000, input, out)
        assertEquals(6, input.available())
        assertEquals(0, out.size())
        for (header in listOf("", "gh-v1", "gh-v2\n", "gh-v1\r\n", "\ngh-v1\n")) {
            assertEquals("", invoke(header))
        }
        assertEquals("sample\n", invoke())
    }

    @Test fun accountSwitchLogoutAndInvalidInputRevokeOldGrants() {
        bridge.setRun(1)
        assertTrue(clients.isEmpty())
        assertTrue(bridge.setAccount("first"))
        assertTrue(bridge.setAccount(mapOf("token" to "second")))
        assertEquals("", invoke(index = 0))
        assertEquals("second\n", invoke())
        assertTrue(bridge.setAccount(null))
        assertEquals(2, closed)
        assertEquals("", invoke())
        for (bad in listOf("", "a b", "a\nb", "a\r", "a\u0000", "你好", "x".repeat(4096), 42)) {
            assertTrue(bridge.setAccount("allowed"))
            assertFalse(bridge.setAccount(bad))
            assertEquals("", invoke())
        }
        assertTrue(bridge.setAccount("x".repeat(4095)))
        assertEquals(4096, invoke().length)
    }

    @Test fun logoutWhileReadingLastBytePreventsReply() {
        bridge.setRun(1)
        bridge.setAccount("sample")
        val out = ByteArrayOutputStream()
        clients.single()(10490, object : ByteArrayInputStream("gh-v1\n".toByteArray()) {
            override fun read(): Int = super.read().also { if (it == 10) bridge.setAccount(null) }
        }, out)
        assertEquals(0, out.size())
        assertEquals(1, closed)
    }

    @Test fun bindFailureIsReportedAndNextExplicitSyncCanRetry() {
        var first = true
        val account = PocketGithubBridge(10490) {
            if (first) throw IOException("Address in use")
            clients += it
            AutoCloseable {}
        }
        account.setRun(4)
        assertFalse(account.setAccount("sample"))
        assertTrue(clients.isEmpty())
        first = false
        assertTrue(account.setAccount("sample"))
        assertEquals("sample\n", invoke())
    }
}
