package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test


/** Volatile plaintext map for contract tests only; it is not part of the production API. */
private class MemorySecretStore(initial: Map<String, String> = emptyMap()) : SecretStore {
    private val lock = Any()
    private val values = initial.toMutableMap()

    override suspend fun contains(key: String): Boolean = synchronized(lock) { values.containsKey(key) }
    override suspend fun read(key: String): String? = synchronized(lock) { values[key] }
    override suspend fun readAll(): Map<String, String> = synchronized(lock) { values.toMap() }

    override suspend fun write(key: String, value: String) {
        synchronized(lock) { values[key] = value }
    }

    override suspend fun delete(key: String) {
        synchronized(lock) { values.remove(key) }
    }

    override suspend fun deleteAll() {
        synchronized(lock) { values.clear() }
    }
}

class MemorySecretStoreTest {
    @Test
    fun namespacedStoreReadsWritesAndDeletesOnlyItsOwnKeys() = runBlocking {
        val backing = MemorySecretStore()
        val remote = NamespacedSecretStore(backing, "remote.")
        val provider = NamespacedSecretStore(backing, "provider_key_")

        remote.write("ssh.password", "remote-secret")
        provider.write("local", "provider-secret")

        assertEquals("remote-secret", remote.read("ssh.password"))
        assertEquals(mapOf("ssh.password" to "remote-secret"), remote.readAll())
        assertEquals(mapOf("local" to "provider-secret"), provider.readAll())
        assertTrue(remote.contains("ssh.password"))
        assertFalse(remote.contains("local"))

        remote.delete("ssh.password")
        assertNull(remote.read("ssh.password"))
        assertEquals("provider-secret", provider.read("local"))
    }
}
