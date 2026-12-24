package io.github.kouzakiumi.dsh_pocket.diagnostics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrashEvidenceTest {
    @Test
    fun errorTypesAreWhitelistedWithoutRetainingMessages() {
        assertEquals("OutOfMemoryError", CrashEvidence.errorType("java.lang.OutOfMemoryError"))
        assertEquals("StackOverflowError", CrashEvidence.errorType("java.lang.StackOverflowError"))
        assertEquals("IllegalStateException", CrashEvidence.errorType("java.lang.IllegalStateException"))
        assertEquals("NullPointerException", CrashEvidence.errorType("java.lang.NullPointerException"))
        assertEquals("IndexOutOfBoundsException", CrashEvidence.errorType("java.lang.IndexOutOfBoundsException"))
        assertEquals("OtherError", CrashEvidence.errorType("example.PrivateTokenError"))
        assertEquals("OtherError", CrashEvidence.errorType(null))
    }

    @Test
    fun stackLocationsKeepOnlyBoundedAppAndFrameworkFrames() {
        val stack = listOf(
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.nativeui.NativeFontPanelView", "render", "NativeFontPanelView.kt", 42),
            StackTraceElement("io.flutter.embedding.engine.dart.DartMessenger", "invokeHandler", "DartMessenger.java", 880),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 942),
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.Private", "call", "/home/private.kt", 7),
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.NoFile", "call", null, 7),
        )
        val locations = CrashEvidence.stackLocations(stack.asSequence())
        assertEquals(
            "io.github.kouzakiumi.dsh_pocket.nativeui.NativeFontPanelView(NativeFontPanelView.kt:42)\n" +
                "io.flutter.embedding.engine.dart.DartMessenger(DartMessenger.java:880)",
            locations,
        )
        assertFalse(locations.contains("PRIVATE_CHAT"))
        assertFalse(locations.contains("/home/"))
        assertTrue(locations.length <= 2048)
    }

    @Test
    fun stackLocationsAreLimitedToSixLines() {
        val stack = (1..10).map { line ->
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.Frame$line", "call", "Frame.kt", line)
        }
        assertEquals(6, CrashEvidence.stackLocations(stack.asSequence()).lineSequence().count())
    }
}
