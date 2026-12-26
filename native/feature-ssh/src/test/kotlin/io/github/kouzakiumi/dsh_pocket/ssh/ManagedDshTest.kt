package io.github.kouzakiumi.dsh_pocket.ssh

import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ManagedDshTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun acceptsOnlyAnExactCompleteMarkedLoopbackLaunchLine(): Unit = runBlocking {
        val parsed = LaunchReply("tag")
        parsed.write("login banner http://127.0.0.1:10/?token=wrong\ntag home /home/me\r\n".toByteArray())
        parsed.write("tag started dsh web: http://127.0.0.1:4300/?token=a%2Bb".toByteArray())
        assertFalse(parsed.result.isCompleted)
        parsed.write('\n'.code)
        val endpoint = parsed.result.await()
        assertEquals(4300, endpoint.port)
        assertEquals("a+b", endpoint.token)
        assertEquals("/home/me", endpoint.home)
        assertFalse(endpoint.toString().contains("a+b"))
        parsed.close()
    }

    @Test fun missingCommandsTimeoutConflictsAndMalformedUrlsAreSanitized(): Unit = runBlocking {
        val cases = listOf(
            "nodsh" to Problem.MISSING_DSH,
            "timeout" to Problem.START_TIMEOUT,
            "exited" to Problem.DSH_EXITED,
            "shared" to Problem.SHARED,
            "started http://localhost:1234/?token=private" to Problem.START,
            "started http://127.0.0.1:70000/?token=private" to Problem.START,
            "started http://127.0.0.1:1234/?token=private&token=second" to Problem.START,
            "reuse http://127.0.0.1:2000/?token=" to Problem.SHARED,
            "x".repeat(40_000) to Problem.START,
        )
        for ((text, reason) in cases) {
            val reply = LaunchReply("test")
            reply.write("test $text\n".toByteArray())
            reply.close()
            val error = runCatching { reply.result.await() }.exceptionOrNull() as SshFailure
            assertEquals(reason, error.reason)
            assertFalse(error.stackTraceToString().contains("private"))
        }
    }

    @Test fun protectsShellArgumentsAndResolvesWindowsAndPosixPaths() {
        assertEquals("\"\$HOME\"/'a b'", ManagedDsh.path("~/a b"))
        assertEquals("'/srv/it'\\''s'", ManagedDsh.path("/srv/it's"))
        assertEquals("/home/me/code", ManagedDsh.resolve("~/code", "/home/me/"))
        assertEquals("C:/workspace", ManagedDsh.resolve("/c/workspace", "C:/Users/me"))
        assertEquals("/c/workspace", ManagedDsh.resolve("/c/workspace", "/home/me"))
        assertEquals("C:/Users/me", ManagedDsh.resolve("~", "C:/Users/me"))
        assertEquals("\"\$HOME\"/'.nvm/bin/dsh' 'web'", ManagedDsh.arguments("~/.nvm/bin/dsh web"))
        assertEquals("'dsh' '--profile' 'one two' 'web'", ManagedDsh.arguments("dsh --profile 'one two' web"))
        assertTrue(runCatching { ManagedDsh.arguments("dsh --host=0.0.0.0 web") }.isFailure)
        assertTrue(runCatching { ManagedDsh.arguments("dsh web; exit") }.isFailure)
        assertTrue(runCatching { ManagedDsh(fixtureHost.copy(attachOnly = true), ManagedAction.RESTART, false) }.isFailure)
    }

    @Test fun windowsBootstrapKeepsTheUserPathOutOfTheCommandLine() {
        val host = fixtureHost.copy(workingDirectory = "~/space ∆")
        val request = ManagedDsh(host, ManagedAction.OPEN, windows = true)
        assertFalse(request.command.contains("space"))
        val launcher = String(Base64.getDecoder().decode(request.command.substringAfterLast(' ')), Charsets.UTF_16LE)
        assertTrue(launcher.contains("GitForWindows"))
        assertTrue(launcher.contains("DSHAPP_SCRIPT"))
        val script = String(Base64.getDecoder().decode(String(request.input).trim()))
        assertTrue(script.contains("WINDOWS=yes"))
        assertTrue(script.contains("space ∆"))
        assertTrue(script.contains("TAG=" + request.marker))
    }

    @Test fun importsPrivateMaterialButRejectsAPublicOrOversizedFile() {
        val pem = "-----BEGIN OPENSSH PRIVATE KEY-----\nfixture\n-----END OPENSSH PRIVATE KEY-----"
        assertEquals(pem, readKey(pem.byteInputStream()))
        assertTrue(runCatching { readKey("ssh-ed25519 fixture".byteInputStream()) }.isFailure)
        assertTrue(runCatching { readKey((pem + " ".repeat(MAX_KEY_BYTES)).byteInputStream()) }.isFailure)
    }

    @Test fun shellFixtureReusesTheTrackedProcessAndRefusesReplacementWithoutConsent(): Unit = runBlocking {
        assumeTrue(File("/proc/self/stat").exists() && File("/bin/sh").canExecute())
        val home = folder.newFolder("isolated")
        val state = File(home, ".dsh-app-remote").apply { mkdir() }
        val log = File(state, "web.log")
        val first = "dsh web: http://127.0.0.1:8721/?token=fixture\n".toByteArray()
        log.writeBytes(first)
        File(state, "web.cmd").writeText(DEFAULT_COMMAND)
        // The only tracked PID in this fixture is the shell running our test input.
        val prelude = """
            echo ${'$'}${'$'} > "${'$'}HOME/.dsh-app-remote/web.pid"
            awk '{print ${'$'}22}' /proc/${'$'}${'$'}/stat > "${'$'}HOME/.dsh-app-remote/web.st"
        """.trimIndent() + "\n"
        suspend fun run(host: SshHost): DshEndpoint {
            val plan = ManagedDsh(host, ManagedAction.OPEN, false)
            val process = ProcessBuilder("/bin/sh", "-s").apply {
                environment()["HOME"] = home.absolutePath
                directory(home)
            }.start()
            try {
                process.outputStream.use {
                    it.write(prelude.toByteArray())
                    it.write(plan.input)
                }
                assertTrue(process.waitFor(10, TimeUnit.SECONDS))
                val output = LaunchReply(plan.marker)
                output.use { process.inputStream.copyTo(it) }
                return output.result.await()
            } finally {
                process.destroy()
            }
        }
        assertEquals(8721, run(fixtureHost).port)
        val conflict = runCatching { run(fixtureHost.copy(launchCommand = "dsh --profile new web")) }.exceptionOrNull()
        assertEquals(Problem.SHARED, (conflict as SshFailure).reason)
        assertArrayEquals(first, log.readBytes())
    }
}
