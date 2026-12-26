package io.github.kouzakiumi.dsh_pocket.computer

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsChange
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsValue
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ComputerPrefs : PrefsStore {
    private val values = ConcurrentHashMap<String, String>()
    private val updates = MutableSharedFlow<PrefsChange>(extraBufferCapacity = 8)
    var enabled = true
    override fun contains(key: String) = values.containsKey(key)
    override fun keys(): Set<String> = values.keys
    override fun value(key: String): PrefsValue? = values[key]?.let { PrefsValue.PrefsString(it) }
    override fun snapshot(): Map<String, PrefsValue> = values.mapValues { PrefsValue.PrefsString(it.value) }
    override fun boolean(key: String): Boolean? = null
    override fun long(key: String): Long? = null
    override fun double(key: String): Double? = null
    override fun string(key: String) = values[key]
    override fun stringList(key: String): List<String>? = null
    override fun putBoolean(key: String, value: Boolean) = false
    override fun putLong(key: String, value: Long) = false
    override fun putDouble(key: String, value: Double) = false
    override fun putStringList(key: String, value: List<String>) = false
    override fun putString(key: String, value: String): Boolean {
        if (!enabled) return false
        values[key] = value
        updates.tryEmit(PrefsChange(key, PrefsValue.PrefsString(value)))
        return true
    }
    override fun remove(key: String) = values.remove(key) != null
    override fun clear(): Boolean = error("Unexpected clear")
    override fun changes(keys: Set<String>?) = updates
}

internal class ComputerSecrets : SecretStore {
    val values = mutableMapOf<String, String>()
    override suspend fun contains(key: String) = key in values
    override suspend fun read(key: String) = values[key]
    override suspend fun readAll(): Map<String, String> = error("Unexpected readAll")
    override suspend fun write(key: String, value: String) { values[key] = value }
    override suspend fun delete(key: String) = error("Unexpected deletion")
    override suspend fun deleteAll() = error("Unexpected deletion")

    fun seedFromFixture() {
        val keys = desktopVectors().getJSONObject("staticKeys").getJSONObject("initiator")
        values["remote.gateway.private"] = keys.getString("privateKey")
        values["remote.gateway.public"] = keys.getString("publicKey")
    }
}

class ComputerStoreTest {
    private val prefs = ComputerPrefs()
    private val secrets = ComputerSecrets()
    private val store = ComputerStore(prefs, secrets)
    private val offer = checkNotNull(ComputerOffer.parse(desktopVectors().getJSONObject("link").getString("text")))

    @Test fun flutterFormatRoundTripPreservesUnknownRecordsAndOmitsSecrets() {
        prefs.putString("paired_computers", """[{"future":1}]""")
        val computer = offer.computer
        store.remember(computer, pairing = true)
        val raw = checkNotNull(prefs.string("paired_computers"))
        assertFalse(raw.contains(offer.secret))
        assertEquals(setOf("key", "name", "addresses"), JSONArray(raw).getJSONObject(1).keys().asSequence().toSet())
        assertEquals(computer, store.all().single())
        val edited = computer.lastUsed(computer.addresses.last()).copy(name = "Office")
        store.remember(edited, pairing = false)
        assertEquals(edited, store.all().single())
        prefs.putString("active_host", """{"kind":"computer","id":"${computer.id}"}""")
        store.forget(edited)
        assertTrue(store.all().isEmpty())
        assertNull(prefs.string("active_host"))
        assertEquals(1, JSONArray(checkNotNull(prefs.string("paired_computers"))).getJSONObject(0).getInt("future"))
        assertThrows(ComputerFailure::class.java) { store.remember(computer, pairing = false) }
    }

    @Test fun preserveUnrelatedHostAndReportWriteFailures() {
        val computer = offer.computer
        prefs.putString("active_host", """{"kind":"ssh","id":"${computer.id}"}""")
        store.remember(computer, true)
        store.forget(computer)
        assertTrue(prefs.contains("active_host"))
        prefs.enabled = false
        assertThrows(ComputerFailure::class.java) { store.remember(computer, true) }
        assertTrue(store.all().isEmpty())
    }

    @Test fun identityIsCreatedOnlyForPairingAndRestoredAfterInterruption() = runBlocking {
        assertThrows(ComputerFailure::class.java) { runBlocking { store.identity(false) } }
        assertTrue(secrets.values.isEmpty())
        val key = store.identity(true).use { it.publicKeyBase64Url }
        assertEquals(setOf("remote.gateway.private", "remote.gateway.public"), secrets.values.keys)
        assertTrue(prefs.keys().isEmpty())
        secrets.values.remove("remote.gateway.public")
        assertEquals(key, store.identity(false).use { it.publicKeyBase64Url })
        assertEquals(key, secrets.values["remote.gateway.public"])
    }

    @Test fun doNotReplaceMismatchedKeystoreIdentity() {
        secrets.seedFromFixture()
        secrets.values["remote.gateway.public"] = offer.computer.key
        val saved = secrets.values.toMap()
        assertThrows(ComputerFailure::class.java) { runBlocking { store.identity(true) } }
        assertEquals(saved, secrets.values)
    }
}
