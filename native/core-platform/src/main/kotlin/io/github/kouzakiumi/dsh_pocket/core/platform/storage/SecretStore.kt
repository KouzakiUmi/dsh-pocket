package io.github.kouzakiumi.dsh_pocket.core.platform.storage

/** Failure classification for credential storage. There is intentionally no plaintext fallback. */
class SecretStoreException(
    val reason: Reason,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Reason {
        /** A legacy or future cipher marker cannot be read safely by this implementation. */
        UNSUPPORTED_ALGORITHM,

        /** The AndroidKeyStore key or wrapped application key is absent, invalid, or unusable. */
        KEY_UNAVAILABLE,

        /** Ciphertext or key material cannot be authenticated/decrypted. Existing bytes are left untouched. */
        CORRUPT_DATA,

        /** The platform secret storage backend itself failed. */
        STORAGE_UNAVAILABLE,
    }
}

/**
 * Application secret storage contract.
 *
 * Keys are raw logical secret ids (`deepseek_api_key`, `provider_key_<id>`, …).
 * Feature modules own their namespaces; use [NamespacedSecretStore] rather than
 * storing secrets in preferences. Implementations must fail closed when the
 * keystore or ciphertext is unavailable: never write or return plaintext as a
 * compatibility fallback.
 */
interface SecretStore {
    suspend fun contains(key: String): Boolean
    suspend fun read(key: String): String?
    suspend fun readAll(): Map<String, String>
    suspend fun write(key: String, value: String)
    suspend fun delete(key: String)

    /** Removes all secrets in this store. Call only after explicit user confirmation. */
    suspend fun deleteAll()
}

/** Adds a feature-owned namespace without baking remote/provider policy into the platform store. */
class NamespacedSecretStore(
    private val delegate: SecretStore,
    private val prefix: String,
) : SecretStore {
    init {
        require(prefix.isNotEmpty()) { "Secret namespace prefix must not be empty" }
    }

    private fun namespaced(key: String): String {
        require(key.isNotEmpty()) { "Secret key must not be empty" }
        return prefix + key
    }

    override suspend fun contains(key: String): Boolean = delegate.contains(namespaced(key))
    override suspend fun read(key: String): String? = delegate.read(namespaced(key))

    /** Reads only this namespace and strips the namespace from returned keys. */
    override suspend fun readAll(): Map<String, String> = delegate.readAll()
        .filterKeys { it.startsWith(prefix) }
        .mapKeys { (key, _) -> key.substring(prefix.length) }

    override suspend fun write(key: String, value: String) = delegate.write(namespaced(key), value)
    override suspend fun delete(key: String) = delegate.delete(namespaced(key))

    override suspend fun deleteAll() {
        for (key in readAll().keys) delete(key)
    }
}
