package io.github.kouzakiumi.dsh_pocket.ssh

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FakeVault : SecretStore {
    val entries = LinkedHashMap<String, String>()
    var rejectRead: String? = null
    var rejectWrite: String? = null
    var afterMutation: () -> Unit = {}
    override suspend fun contains(key: String) = key in entries
    override suspend fun read(key: String): String? {
        if (rejectRead == key) error("unreadable ciphertext")
        return entries[key]
    }

    override suspend fun write(key: String, value: String) {
        if (key == rejectWrite) error("write refused")
        entries[key] = value
        afterMutation()
    }

    override suspend fun delete(key: String) {
        entries.remove(key)
        afterMutation()
    }
    override suspend fun readAll(): Map<String, String> = error("do not enumerate other credentials")
    override suspend fun deleteAll(): Unit = error("do not clear the store")
}

internal class BookFixture(var raw: String? = null) {
    var refuseCommit = false
    var afterCommit: () -> Unit = {}
    var refuseForget = false
    val forgotten = mutableListOf<String>()
    val vault = FakeVault()
    val book = SshBook(
        { raw },
        { next ->
            val accepted = !refuseCommit
            raw = next
            afterCommit()
            accepted
        },
        vault,
        { id -> forgotten += id; !refuseForget },
    )
}

internal val fixtureHost = SshHost("ssh-test", "Desk", LOOPBACK, "fixture", port = 2222)
internal val fixturePin = HostPin("ssh-ed25519", sshFingerprint("server".toByteArray()))
internal val fixturePassword = SshSecrets(password = "fixture-secret")

class SshBookTest {
    @Test fun executionSnapshotCapturesTheSecretGenerationWithoutReadingSecrets(): Unit = runBlocking {
        val fixture = BookFixture()
        val saved = fixtureHost.copy(pin = fixturePin)
        fixture.book.save(null, saved, fixturePassword)
        fixture.vault.rejectRead = "remote.ssh.ssh-test.password"
        val snapshot = fixture.book.execProfiles().first().getValue(saved.id)
        assertTrue(snapshot.origin.current())
        fixture.vault.rejectRead = null
        fixture.book.save(saved, saved, SshSecrets(password = "next"))
        assertFalse(snapshot.origin.current())
        assertTrue(fixture.book.execProfiles().first().getValue(saved.id).origin.current())
        fixture.raw = "broken"
        assertTrue(fixture.book.execProfiles().first().isEmpty())
    }

    @Test fun renameKeepsTheSourceButChangingAPasswordRetiresIt(): Unit = runBlocking {
        val state = BookFixture()
        val book = state.book
        val trusted = fixtureHost.copy(pin = fixturePin)
        book.save(null, trusted, fixturePassword)
        state.vault.afterMutation = { assertTrue("remote.ssh.ssh-test.password" in state.vault.entries) }
        val source = book.origin(trusted)
        val renamed = trusted.copy(name = "Home")
        book.save(trusted, renamed, fixturePassword)
        assertTrue(source.current())
        assertEquals(fixturePassword.password, source.credentials(trusted).password)
        book.save(renamed, renamed, SshSecrets(password = "new"))
        assertFalse(source.current())
    }

    @Test fun readsFlutterFieldsPreservesExtensionsAndScopesCredentials(): Unit = runBlocking {
        val state = BookFixture(
            """[{"id":"ssh-test","name":"Desk","host":"127.0.0.1","port":2222,
                "user":"fixture","future":42}]""",
        )
        state.vault.entries["remote.ssh.ssh-test.password"] = "fixture-secret"
        val host = state.book.hosts().single()
        assertEquals(fixtureHost, host)
        assertEquals("fixture-secret", state.book.credentials(host).password)
        state.book.pin(host, fixturePin)
        val trusted = state.book.hosts().single()
        assertEquals(fixturePin, trusted.pin)
        assertTrue("future" in Json.parseToJsonElement(state.raw!!).jsonArray.single().jsonObject)
        assertFalse(state.raw!!.contains("fixture-secret"))
        assertTrue(runCatching { state.book.pin(host, fixturePin.copy(fingerprint = "other")) }.isFailure)
        assertEquals(trusted, state.book.hosts().single())
    }

    @Test fun authSwitchAndRemovalOnlyTouchThisHost(): Unit = runBlocking {
        val state = BookFixture()
        val other = "remote.ssh.ssh-other.password"
        state.vault.entries[other] = "unrelated"
        state.book.save(null, fixtureHost, fixturePassword)
        val next = fixtureHost.copy(privateKey = true, attachOnly = true, remotePort = 8765)
        val secrets = SshSecrets(
            privateKey = "-----BEGIN OPENSSH PRIVATE KEY-----\nfixture-key\n-----END OPENSSH PRIVATE KEY-----",
            passphrase = "fixture-passphrase",
            attachToken = " fixture-token ",
        )
        state.book.save(fixtureHost, next, secrets)
        val moved = state.book.hosts().single()
        assertEquals(next.copy(viewOrigin = fixtureHost.viewTarget), moved)
        val loaded = state.book.credentials(moved)
        assertEquals("", loaded.password)
        assertEquals("fixture-token", loaded.attachToken)
        assertEquals(secrets.privateKey, loaded.privateKey)
        assertEquals(secrets.passphrase, loaded.passphrase)
        assertFalse(state.raw!!.contains("fixture-"))
        assertFalse(loaded.toString().contains("fixture-"))
        assertFalse("remote.ssh.ssh-test.password" in state.vault.entries)
        assertTrue(state.forgotten.isEmpty())
        state.book.remove(moved)
        assertEquals(listOf(next.id), state.forgotten)
        assertTrue(state.book.hosts().isEmpty())
        assertEquals(mapOf(other to "unrelated"), state.vault.entries)
    }

    @Test fun retargetingAStoredBookmarkKeepsBothViewsAcrossReopenAndFirstTrust(): Unit = runBlocking {
        val state = BookFixture()
        state.book.save(null, fixtureHost, fixturePassword)
        val first = state.book.hosts().single()
        assertEquals(first.id, first.viewId)
        // The original target is the compact JSON tuple also used by upstream.
        assertEquals("b78e99e3aed471482e55c56420885a1336308819383d42ef117c82014f885fc7", first.viewTarget)
        state.book.pin(first, fixturePin)
        val trusted = state.book.hosts().single()
        val renamed = trusted.copy(name = "Renamed", compression = false)
        state.book.save(trusted, renamed, fixturePassword)
        assertEquals(first.id, state.book.hosts().single().viewId)

        val editor = SshDraft(renamed, fixturePassword)
        editor.host = "two.invalid"
        editor.password = "replacement"
        val (other, login) = editor.snapshot()
        state.book.save(renamed, other, login)
        val second = state.book.hosts().single()
        assertEquals(first.id, second.id)
        assertEquals(first.viewTarget, second.viewOrigin)
        assertEquals(first.id + "@" + second.viewTarget, second.viewId)
        state.book.pin(second, fixturePin)
        val reopened = BookFixture(state.raw).book.hosts().single()
        assertEquals(second.viewId, reopened.viewId)

        state.book.save(reopened, first, fixturePassword)
        val back = state.book.hosts().single()
        assertEquals(first.id, back.viewId)
        state.book.save(back, other, login)
        assertEquals(second.viewId, state.book.hosts().single().viewId)
    }

    @Test fun viewIdentityTracksTheSshLoginAndDshInstanceButNotTransportPreferences() {
        val original = fixtureHost.copy(viewOrigin = fixtureHost.viewTarget)
        for (other in listOf(original.copy(host = "other"), original.copy(port = 22), original.copy(user = "other"),
            original.copy(attachOnly = true), original.copy(launchCommand = "dsh --profile other web"))) {
            assertFalse(original.viewId == other.viewId)
        }
        val attached = original.copy(attachOnly = true)
        assertFalse(attached.viewId == attached.copy(remotePort = 8080).viewId)
        assertEquals(attached.viewId, attached.copy(launchCommand = "unused").viewId)
        assertEquals(original.viewId, original.copy(remotePort = 8080, privateKey = true,
            name = "changed", pin = fixturePin, compression = false).viewId)
    }

    @Test fun failedRemovalKeepsTheHostItsCredentialsAndTheOriginalRetry(): Unit = runBlocking {
        val state = BookFixture()
        state.book.save(null, fixtureHost, fixturePassword)
        val source = state.book.origin(fixtureHost)
        state.refuseCommit = true
        assertTrue(runCatching { state.book.remove(fixtureHost) }.isFailure)
        assertTrue(state.forgotten.isEmpty())
        state.refuseCommit = false
        state.refuseForget = true
        assertTrue(runCatching { state.book.remove(fixtureHost) }.isFailure)
        assertEquals(listOf(fixtureHost.id), state.forgotten)
        assertEquals(fixtureHost, state.book.hosts().single())
        assertTrue(source.current())
        assertEquals(fixturePassword.password, source.credentials(fixtureHost).password)
    }

    @Test fun missingOrCorruptMetadataAndFailedSecretReadsNeverOverwriteExistingBytes(): Unit = runBlocking {
        for (raw in listOf(
            "broken", "[null]", """[{"id":"a","host":"h","user":"u","dshMode":"attachOnly"}]""",
            """[{"id":"a","host":"h","user":"u","dshMode":"unknown"}]""",
            """[{"id":"a","host":"h","user":"u","hostKeyType":"ssh-ed25519"}]""",
            """[{"id":"a","host":"h","user":"u"},{"id":"a","host":"b","user":"v"}]""",
        )) {
            val state = BookFixture(raw)
            assertTrue(runCatching { state.book.hosts() }.isFailure)
            assertTrue(runCatching { state.book.save(null, fixtureHost, fixturePassword) }.isFailure)
            assertEquals(raw, state.raw)
            assertTrue(state.vault.entries.isEmpty())
        }
        val state = BookFixture()
        state.book.save(null, fixtureHost, fixturePassword)
        val known = state.raw
        val before = state.vault.entries.toMap()
        state.vault.rejectRead = "remote.ssh.ssh-test.passphrase"
        assertTrue(runCatching { state.book.credentials(fixtureHost) }.isFailure)
        assertTrue(runCatching { state.book.save(fixtureHost, fixtureHost, SshSecrets("replacement")) }.isFailure)
        assertEquals(known, state.raw)
        assertEquals(before, state.vault.entries)
        state.vault.rejectRead = null
        assertEquals(fixturePassword.password, state.book.credentials(fixtureHost).password)
    }

    @Test fun failedCommitOrSecondSecretWriteRollsBackThePreviousCredential(): Unit = runBlocking {
        for (prefsFailure in listOf(false, true)) {
            val state = BookFixture()
            state.book.save(null, fixtureHost, fixturePassword)
            val stored = state.raw
            val before = state.vault.entries.toMap()
            val origin = state.book.origin(fixtureHost)
            state.refuseCommit = prefsFailure
            state.afterCommit = {
                assertTrue(state.vault.entries.isEmpty()) // Including the transition back to the original host.
                state.refuseCommit = false
            }
            if (!prefsFailure) state.vault.rejectWrite = "remote.ssh.ssh-test.attachToken"
            val error = runCatching {
                state.book.save(
                    fixtureHost, fixtureHost.copy(attachOnly = true),
                    SshSecrets("replacement", attachToken = "new-token"),
                )
            }.exceptionOrNull()
            assertEquals(Problem.SAVE, (error as SshFailure).reason)
            assertEquals(stored, state.raw)
            assertEquals(before, state.vault.entries)
            assertTrue(origin.current())
        }
    }

    @Test fun retargetNeverExposesEitherCredentialToTheOtherServerAtAnyWriteBoundary(): Unit = runBlocking {
        // Each restart sees only the bookmark JSON and the ordinary fixed secret keys.
        val state = BookFixture()
        val first = fixtureHost.copy(attachOnly = true)
        val next = first.copy(host = "two.invalid", remotePort = 8900)
        state.book.save(null, first, SshSecrets("password-a", attachToken = "token-a"))
        val snapshots = mutableListOf<BookFixture>()
        fun record() {
            snapshots += BookFixture(state.raw).also { it.vault.entries.putAll(state.vault.entries) }
        }
        state.vault.afterMutation = ::record
        state.afterCommit = ::record
        state.book.save(first, next, SshSecrets("password-b", attachToken = "token-b"))
        assertEquals(5, snapshots.size)
        for ((index, restarted) in snapshots.withIndex()) {
            val host = restarted.book.hosts().single()
            val original = index < 2
            assertEquals(if (original) first.host else next.host, host.host)
            val auth = restarted.book.credentials(host)
            val suffix = if (original) "a" else "b"
            assertTrue(auth.password.isEmpty() || auth.password == "password-$suffix")
            assertTrue(auth.attachToken.isEmpty() || auth.attachToken == "token-$suffix")
            assertEquals(index == snapshots.lastIndex, runCatching { auth.forHost(host) }.isSuccess)
        }
        assertTrue(snapshots[2].vault.entries.isEmpty())
    }

    @Test fun aRefusedRollbackCannotRefillTheUnverifiedDestination(): Unit = runBlocking {
        val state = BookFixture()
        state.book.save(null, fixtureHost, fixturePassword)
        val origin = state.book.origin(fixtureHost)
        state.refuseCommit = true
        val error = runCatching {
            state.book.save(fixtureHost, fixtureHost.copy(host = "other.invalid"), SshSecrets("replacement"))
        }.exceptionOrNull()
        assertEquals(Problem.SAVE, (error as SshFailure).reason)
        assertTrue(state.vault.entries.isEmpty())
        assertFalse(origin.current())
        assertTrue(runCatching { state.book.credentials(fixtureHost).forHost(fixtureHost) }.isFailure)
    }

    @Test fun retargetVerifiesTheSavedDestinationBeforeWritingAnyCredentials(): Unit = runBlocking {
        val state = BookFixture()
        state.book.save(null, fixtureHost, fixturePassword)
        val elsewhere = fixtureHost.copy(host = "unexpected.invalid")
        state.afterCommit = { state.raw = "[${elsewhere.encode()}]" }
        val error = runCatching {
            state.book.save(fixtureHost, fixtureHost.copy(host = "other.invalid"), SshSecrets("replacement"))
        }.exceptionOrNull()
        assertEquals(Problem.SAVE, (error as SshFailure).reason)
        assertEquals(elsewhere, state.book.hosts().single())
        assertTrue(state.vault.entries.isEmpty())
    }

    @Test fun changingDestinationCannotCarryOldSecretsOrPins(): Unit = runBlocking {
        val original = fixtureHost.copy(pin = fixturePin, attachOnly = true)
        val draft = SshDraft(original, SshSecrets(password = "hidden", attachToken = "existing"))
        assertEquals("", draft.password)
        assertEquals("", draft.token)
        assertEquals("hidden", draft.snapshot().second.password)
        draft.remotePort = "3090"
        assertEquals(Problem.ATTACH, (runCatching { draft.snapshot() }.exceptionOrNull() as SshFailure).reason)
        draft.token = "new-token"
        draft.port = "2223"
        assertNull(draft.pin)
        assertFalse(draft.keepPassword)
        assertEquals(Problem.PASSWORD, (runCatching { draft.snapshot() }.exceptionOrNull() as SshFailure).reason)
        draft.password = "new"
        draft.accept(draft.snapshot().first, fixturePin.copy(fingerprint = "changed"))
        draft.port = " 2222 "
        assertEquals(fixturePin, draft.pin)
        draft.reset()
        assertNull(draft.pin)
    }
}
