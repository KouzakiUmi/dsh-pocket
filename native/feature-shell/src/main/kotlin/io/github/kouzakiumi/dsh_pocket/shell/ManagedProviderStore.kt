package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderApi
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderKeyBinding
import io.github.kouzakiumi.dsh_pocket.settings.providerKeyRecord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json

/** A separate login-only reader. Neither an editor nor a remote carrier gets the vault. */
internal suspend fun ChatConnection.restoreProviderKeys(
    saved: suspend () -> SecretStore?,
    stillSigningIn: () -> Boolean,
): Int {
    if (run?.safeMode != false || !stillSigningIn()) return 0
    val local = localExecCarrier() ?: return 0
    fun ownsLogin() = stillSigningIn() && localExecCarrier() === local
    return try {
        // The pre-existing engine remains usable when the vault is locked or the adapter
        // is offline. Do not keep the user at sign-in through the normal 30s RPC timeout.
        withTimeoutOrNull(5000L) {
            val vault = saved() ?: return@withTimeoutOrNull 0
            ProviderApi(local).restoreLocalKeys(::ownsLogin, read = { route ->
                vault.read(if (route == null) "deepseek_api_key" else "provider_key_$route")
            }, matches = { binding -> vault.matchesDestination(binding) })
        } ?: 0
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        0
    }
}

internal suspend fun SecretStore.matchesDestination(binding: ProviderKeyBinding): Boolean {
    // Older Flutter versions stored just the route. Only an unambiguous generated
    // reference is eligible in that case (already checked by ProviderApi).
    val record = read("phone_operator_binding_${binding.route}") ?: return true
    return Json.parseToJsonElement(record) == providerKeyRecord(binding)
}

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
