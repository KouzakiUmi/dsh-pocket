package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** A provider editor may update the on-device copy only for its live engine login. */
internal class ManagedProviderStore(
    private val store: SecretStore,
    private val current: () -> Boolean,
) : SecretStore {
    private suspend fun checkWrite(key: String) {
        currentCoroutineContext().ensureActive()
        require(key == "deepseek_api_key" || key.startsWith("provider_key_") || key.startsWith("phone_operator_binding_"))
        check(current()) { "The local engine changed" }
    }

    override suspend fun write(key: String, value: String) {
        checkWrite(key)
        store.write(key, value)
    }

    override suspend fun delete(key: String) {
        checkWrite(key)
        store.delete(key)
    }

    override suspend fun contains(key: String): Boolean = error("Write-only provider access")
    override suspend fun read(key: String): String? = error("Write-only provider access")
    override suspend fun readAll(): Map<String, String> = error("Write-only provider access")
    override suspend fun deleteAll(): Unit = error("Cannot clear unrelated credentials")
}
