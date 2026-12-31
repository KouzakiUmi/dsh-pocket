package io.github.kouzakiumi.dsh_pocket.ssh

import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import com.jcraft.jsch.JSch
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SshSettingsTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")
    private val host = SshHost("ssh-ui", "Desk", LOOPBACK, "fixture", attachOnly = true)
    private val key = HostPin("ssh-ed25519", sshFingerprint("device".toByteArray()))
    private val given = SshSecrets(password = "saved-password", attachToken = "saved-token")
    private val vault = ConcurrentHashMap<String, String>()
    @Volatile private var wire: String? = null
    @Volatile private var blockReads = false
    private val book = SshBook(
        { wire }, { wire = it; true },
        object : SecretStore {
            override suspend fun read(key: String): String? {
                if (blockReads) error("private-store-message")
                return vault[key]
            }
            override suspend fun contains(key: String) = vault.containsKey(key)
            override suspend fun write(key: String, value: String) { vault[key] = value }
            override suspend fun delete(key: String) { vault.remove(key) }
            override suspend fun readAll(): Map<String, String> = error("unexpected access")
            override suspend fun deleteAll(): Unit = error("unexpected access")
        },
    )
    private val closed = AtomicInteger()
    private val logins = AtomicInteger()
    private val visible = mutableStateOf(true)
    private val connector = SshConnector(
        transport = {
            object : SshTransport {
                override var connected = false
                override suspend fun authenticate(
                    host: SshHost, secrets: SshSecrets, verify: suspend (HostPin) -> Unit,
                ) {
                    verify(key)
                    connected = true
                }
                override suspend fun managed(host: SshHost, action: ManagedAction): DshEndpoint =
                    error("attach-only cannot execute a command")
                override suspend fun probe(port: Int) = Unit
                override fun forward(socket: Socket, port: Int, released: () -> Unit) = released()
                override fun close() {
                    connected = false
                    closed.incrementAndGet()
                }
            }
        },
        login = { _, _, _ -> logins.incrementAndGet(); "dsh-auth-test=fixture" },
    )

    private fun show(onConnected: (SshForward) -> Boolean = { false }) {
        compose.setContent {
            DshTheme(darkTheme = false) {
                if (visible.value) SshSettingsContent(book, connector, strings, {}, onConnected)
            }
        }
        awaitEnabled("ssh-add")
    }

    private fun awaitEnabled(tag: String) {
        compose.waitUntil(8_000) {
            runCatching { compose.onNodeWithTag(tag).assertIsEnabled() }.isSuccess
        }
    }

    private fun tap(tag: String) {
        awaitEnabled(tag)
        compose.onNodeWithTag(tag).performScrollTo().performClick()
    }

    private fun type(tag: String, text: String) {
        awaitEnabled(tag)
        compose.onNodeWithTag(tag).performScrollTo().performTextInput(text)
    }

    @Test fun leavingAChangedFormRequiresDiscardButRevertingTheEditDoesNot() {
        show()
        tap("ssh-add")
        type("ssh-name", "Desk")
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        compose.onNodeWithText(strings.botsKeepEditing).performClick()
        compose.onNodeWithTag("ssh-name").assertTextContains("Desk").performTextClearance()
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        tap("ssh-add")
        type("ssh-password", "temporary")
        compose.onNodeWithContentDescription(strings.commonBack).performClick()
        compose.onNodeWithText(strings.botsDiscard).performClick()
        awaitEnabled("ssh-add")
        assertTrue(vault.isEmpty())
    }

    @Test fun addsAttachOnlyWithoutEchoAndDeletesOnlyAfterConfirmation() {
        show()
        tap("ssh-add")
        type("ssh-host", LOOPBACK)
        type("ssh-user", "fixture")
        type("ssh-password", "hidden-password")
        compose.onNodeWithTag("ssh-password").assert(hasText("hidden-password").not())
        compose.onNodeWithTag("ssh-command").assertExists()
        tap("ssh-attach")
        compose.onNodeWithTag("ssh-command").assertDoesNotExist()
        compose.onNodeWithTag("ssh-restart").assertDoesNotExist()
        type("ssh-token", "hidden-token")
        compose.onNodeWithTag("ssh-token").assert(hasText("hidden-token").not())
        compose.onNodeWithTag("ssh-save").performClick()
        awaitEnabled("ssh-add")
        val saved = runBlocking { book.hosts().single() }
        assertTrue(saved.attachOnly)
        assertFalse(wire.orEmpty().contains("hidden-"))
        tap("ssh-edit-" + saved.id)
        awaitEnabled("ssh-password")
        compose.onNodeWithTag("ssh-password").assert(hasText("hidden-password").not())
        compose.onNodeWithTag("ssh-token").assert(hasText("hidden-token").not())
        compose.onNodeWithTag("ssh-restart").assertDoesNotExist()
        tap("ssh-remove")
        compose.onNodeWithText(strings.commonCancel).performClick()
        assertTrue(vault.isNotEmpty())
        tap("ssh-remove")
        compose.onNodeWithText(strings.commonDelete).performClick()
        awaitEnabled("ssh-add")
        assertTrue(vault.isEmpty())
        assertEquals("[]", wire)
    }

    @Test fun firstUseIsExplicitAndOnlyAnAcceptedHandoffSurvivesLeavingThePage() {
        runBlocking { book.save(null, host, given) }
        var handed: SshForward? = null
        show {
            assertSame(Looper.getMainLooper(), Looper.myLooper())
            handed = it
            visible.value = false
            true
        }
        tap("ssh-connect-ssh-ui")
        awaitEnabled("ssh-trust")
        compose.onNodeWithText(key.fingerprint, substring = true).assertExists()
        assertEquals(0, logins.get())
        compose.onNode(hasText(strings.commonCancel) and hasAnyAncestor(isDialog())).performClick()
        awaitEnabled("ssh-connect-ssh-ui")
        assertNull(runBlocking { book.hosts().single().pin })
        assertEquals(1, closed.get())
        tap("ssh-connect-ssh-ui")
        awaitEnabled("ssh-trust")
        compose.onNodeWithText(strings.remoteHostKeyTrustConnect).performClick()
        compose.waitUntil(8_000) { handed != null }
        compose.waitForIdle()
        val active = checkNotNull(handed)
        try {
            assertTrue(active.current())
            assertEquals(key, runBlocking { book.hosts().single().pin })
            assertEquals(1, logins.get())
            assertEquals(1, closed.get())
        } finally {
            runBlocking { active.close() }
        }
        assertEquals(2, closed.get())
    }

    @Test fun changedPinCannotBeAcceptedInTheConnectDialog() {
        val changed = host.copy(pin = HostPin("ssh-ed25519", sshFingerprint("old".toByteArray())))
        runBlocking { book.save(null, changed, given) }
        show { error("no handoff") }
        tap("ssh-connect-ssh-ui")
        awaitEnabled("ssh-connect-ssh-ui")
        compose.onNodeWithTag("ssh-error").assertTextContains(strings.remoteErrFingerprintChanged, substring = true)
        compose.onNodeWithTag("ssh-trust").assertDoesNotExist()
        assertEquals(0, logins.get())
        assertEquals(changed, runBlocking { book.hosts().single() })
    }

    @Test fun failedSecretReadKeepsEditorClosedAndAllowsRetryWithoutLeakingDetails() {
        runBlocking { book.save(null, host, given) }
        blockReads = true
        show()
        tap("ssh-edit-ssh-ui")
        awaitEnabled("ssh-edit-ssh-ui")
        compose.onNodeWithTag("ssh-save").assertDoesNotExist()
        compose.onNodeWithText("private-store-message", substring = true).assertDoesNotExist()
        blockReads = false
        compose.onNodeWithText(strings.commonRetry).performClick()
        awaitEnabled("ssh-save")
        compose.onNodeWithTag("ssh-save").performClick()
        awaitEnabled("ssh-edit-ssh-ui")
        assertEquals(given.password, runBlocking { book.credentials(host).password })
        assertEquals(given.attachToken, runBlocking { book.credentials(host).attachToken })
    }

    @Test fun androidLoadsTheBundledBouncyCastleAndJschAlgorithms() {
        val client = JSch()
        assertEquals("2.28.10", JSch.VERSION)
        val transport = client.getSession("fixture", LOOPBACK, 22)
        assertTrue(transport.getConfig("kex").contains("curve25519-sha256"))
        // Exercise the same ART classes used with the pinned jdk15to18 provider. No network.
        val ed: com.jcraft.jsch.SignatureEdDSA = com.jcraft.jsch.bc.SignatureEd25519()
        ed.init()
        com.jcraft.jsch.bc.XDH().init("X25519", 32)
        val plan = ManagedDsh(host.copy(attachOnly = false), ManagedAction.OPEN, windows = false)
        assertTrue(String(plan.input).contains(".dsh-app-remote"))
    }
}
