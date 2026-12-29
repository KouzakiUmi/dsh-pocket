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
        assertEquals("IllegalArgumentException", CrashEvidence.errorType("java.lang.IllegalArgumentException"))
        assertEquals("OtherError", CrashEvidence.errorType("java.lang.IllegalArgumentException: PRIVATE"))
        assertEquals("NullPointerException", CrashEvidence.errorType("java.lang.NullPointerException"))
        assertEquals("IndexOutOfBoundsException", CrashEvidence.errorType("java.lang.IndexOutOfBoundsException"))
        assertEquals("OtherError", CrashEvidence.errorType("example.PrivateTokenError"))
        assertEquals("OtherError", CrashEvidence.errorType(null))
    }

    @Test
    fun stackLocationsKeepOnlyBoundedAppAndFrameworkFrames() {
        val stack = listOf(
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity", "render", "NativeMainActivity.kt", 42),
            StackTraceElement("androidx.compose.runtime.ComposerImpl", "apply", "Composer.kt", 880),
            StackTraceElement("android.os.Handler", "handleCallback", "Handler.java", 942),
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.Private", "call", "/home/private.kt", 7),
            StackTraceElement("io.github.kouzakiumi.dsh_pocket.NoFile", "call", null, 7),
        )
        val locations = CrashEvidence.stackLocations(stack.asSequence())
        assertEquals(
            "io.github.kouzakiumi.dsh_pocket.shell.NativeMainActivity(NativeMainActivity.kt:42)\n" +
                "androidx.compose.runtime.ComposerImpl(Composer.kt:880)",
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

    @Test
    fun firstAllowedAppLocationSurvivesADeepComposeStackWithoutLeakingContext() {
        val app = "io.github.kouzakiumi.dsh_pocket.agent"
        val compose = (1..12).map { StackTraceElement("androidx.compose.runtime.Composer", "PRIVATE_METHOD", "Composer.kt", it) }
        val stack = compose + listOf(
            StackTraceElement("$app.Private", "render", "/home/PRIVATE.kt", 9),
            StackTraceElement("$app.Private\nPRIVATE", "render", "Private.kt", 10),
            StackTraceElement("$app.Private", "render", "Private.kt", 10_000_000),
            StackTraceElement("$app.Private", "render", "x".repeat(115) + ".kt", 12),
            StackTraceElement("$app.AgentRouteKt\$Content", "PRIVATE_METHOD", "AgentRoute.kt", 42),
            StackTraceElement("$app.Later", "render", "Later.kt", 43),
        )
        val lines = CrashEvidence.stackLocations(stack.asSequence()).lines()
        val head = (1..5).map { "androidx.compose.runtime.Composer(Composer.kt:$it)" }
        assertEquals(head + "$app.AgentRouteKt\$Content(AgentRoute.kt:42)", lines)
        assertEquals(head + "androidx.compose.runtime.Composer(Composer.kt:6)",
            CrashEvidence.stackLocations(compose.asSequence()).lines())
    }

    @Test
    fun firstSixDistinctFramesStayInOrderWhenAnAppFrameIsAlreadyVisible() {
        val app = "io.github.kouzakiumi.dsh_pocket.agent.Controller"
        val frame = StackTraceElement(app, "PRIVATE_METHOD", "Controller.kt", 1)
        val stack = listOf(frame, frame) + (2..8).map {
            StackTraceElement("androidx.compose.runtime.Composer", "call", "Composer.kt", it)
        }
        assertEquals(listOf("$app(Controller.kt:1)") + (2..6).map { "androidx.compose.runtime.Composer(Composer.kt:$it)" },
            CrashEvidence.stackLocations(stack.asSequence()).lines())
    }
}
