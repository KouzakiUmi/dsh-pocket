package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.nio.charset.StandardCharsets
import java.security.Key
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.Certificate
import java.security.spec.MGF1ParameterSpec
import java.util.Calendar
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import javax.crypto.spec.SecretKeySpec
import javax.security.auth.x500.X500Principal
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * AndroidKeyStore secret store compatible with flutter_secure_storage 11.x's
 * default Android format: RSA/ECB/OAEP key wrapping plus AES/GCM/NoPadding
 * record encryption in the `FlutterSecureStorage` preferences file.
 *
 * It intentionally implements only the non-biometric default format used by
 * DSH Pocket 2.3.x. Removed legacy ciphers and biometric user-authentication
 * keys fail closed with [SecretStoreException]; this class never downgrades a
 * secret to plaintext and never deletes unreadable ciphertext on its own.
 */
class FlutterSecureSecretStore internal constructor(
    context: Context,
    private val dataPrefsName: String,
    private val keyStoragePrefsName: String,
    private val keyAlias: String,
    private val keyPrefix: String,
    private val dispatcher: CoroutineDispatcher,
) : SecretStore {
    /**
     * Namespace-isolated store matching flutter_secure_storage v11 `storageNamespace`:
     * data preferences, config markers, key-storage preferences, and the KeyStore
     * alias all move together. Null/empty keeps the legacy default locations.
     */
    constructor(
        context: Context,
        storageNamespace: String? = null,
        dispatcher: CoroutineDispatcher = Dispatchers.IO,
    ) : this(
        context = context,
        dataPrefsName = storageNamespace?.takeIf { it.isNotEmpty() } ?: DATA_PREFS,
        keyStoragePrefsName = keyStoragePrefsName(storageNamespace),
        keyAlias = defaultKeyAlias(context, storageNamespace),
        keyPrefix = DEFAULT_KEY_PREFIX,
        dispatcher = dispatcher,
    )

    private val appContext = context.applicationContext ?: context
    private val dataPrefs: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences(dataPrefsName, Context.MODE_PRIVATE)
    }
    private val keyPrefs: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences(keyStoragePrefsName, Context.MODE_PRIVATE)
    }
    private val namespacedConfigPrefs: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences(configPrefsName(dataPrefsName), Context.MODE_PRIVATE)
    }
    private val legacyConfigPrefs: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences(LEGACY_CONFIG_PREFS, Context.MODE_PRIVATE)
    }

    private class CachedCipher(val wrapped: String, val cipher: GcmRecordCipher)
    private var cachedCipher: CachedCipher? = null

    override suspend fun contains(key: String): Boolean = withContext(dispatcher) {
        dataPrefs.contains(storageKey(validSecretKey(key)))
    }

    /** First-run routing needs only the existence of a saved provider, never decrypted values. */
    suspend fun hasModelCredential(): Boolean = withContext(dispatcher) {
        val provider = storageKey("provider_key_")
        dataPrefs.contains(storageKey("deepseek_api_key")) ||
            dataPrefs.all.keys.any { it.startsWith(provider) && it.length > provider.length }
    }

    override suspend fun read(key: String): String? = withContext(dispatcher) {
        val storedKey = storageKey(validSecretKey(key))
        if (!dataPrefs.contains(storedKey)) return@withContext null
        val encoded = when (val wire = dataPrefs.all[storedKey]) {
            is String -> wire
            null -> return@withContext null
            else -> throw corrupt("secret '$key' is not stored as ciphertext")
        }
        decryptToString(key, encoded)
    }

    override suspend fun readAll(): Map<String, String> = withContext(dispatcher) {
        val result = LinkedHashMap<String, String>()
        val prefix = storageKeyPrefix()
        for ((storedKey, wire) in dataPrefs.all) {
            if (!storedKey.startsWith(prefix)) continue
            val encoded = wire as? String ?: throw corrupt("secret '$storedKey' is not stored as ciphertext")
            val logicalKey = storedKey.substring(prefix.length)
            result[logicalKey] = decryptToString(logicalKey, encoded)
        }
        result
    }

    override suspend fun write(key: String, value: String) = withContext(dispatcher) {
        val logicalKey = validSecretKey(key)
        val encrypted = encryptBytes(logicalKey, value.toByteArray(StandardCharsets.UTF_8))
        val committed = dataPrefs.edit()
            .putString(storageKey(logicalKey), encodeBase64(encrypted))
            .commit()
        if (!committed) throw storageUnavailable("could not commit secret ciphertext")
    }

    override suspend fun delete(key: String) = withContext(dispatcher) {
        val committed = dataPrefs.edit().remove(storageKey(validSecretKey(key))).commit()
        if (!committed) throw storageUnavailable("could not commit secret deletion")
    }

    override suspend fun deleteAll() = withContext(dispatcher) {
        val editor = dataPrefs.edit()
        val prefix = storageKeyPrefix()
        for (storedKey in dataPrefs.all.keys) {
            if (storedKey.startsWith(prefix)) editor.remove(storedKey)
        }
        if (!editor.commit()) throw storageUnavailable("could not commit secret deletion")
    }

    private fun encryptBytes(key: String, plaintext: ByteArray): ByteArray = try {
        recordCipher().encrypt(plaintext)
    } catch (e: SecretStoreException) {
        throw e
    } catch (e: Exception) {
        throw keyUnavailable("could not encrypt secret '$key' with the AndroidKeyStore key", e)
    }

    private fun decryptToString(key: String, encoded: String): String {
        val ciphertext = try {
            decodeBase64(encoded)
        } catch (e: IllegalArgumentException) {
            throw corrupt("secret '$key' is not valid base64 ciphertext", e)
        }
        return try {
            String(recordCipher().decrypt(ciphertext), StandardCharsets.UTF_8)
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw corrupt("secret '$key' cannot be authenticated or decrypted", e)
        }
    }

    private fun recordCipher(): GcmRecordCipher = synchronized(keyInitializationLock) {
        validateAlgorithmMarkers()
        val wrapped = wrappedKey()
        cachedCipher?.let {
            if (it.wrapped != wrapped) throw keyUnavailable("wrapped AES key changed or disappeared")
            return@synchronized it.cipher
        }
        val cipher = try {
            GcmRecordCipher(loadOrCreateWrappedAesKey(wrapped))
        } catch (e: SecretStoreException) {
            throw e
        } catch (e: Exception) {
            throw keyUnavailable("AndroidKeyStore secret-key initialization failed", e)
        }
        val current = wrappedKey() ?: throw keyUnavailable("wrapped AES key is missing")
        if (wrapped != null && wrapped != current) throw keyUnavailable("wrapped AES key changed during initialization")
        writeAlgorithmMarkersIfMissing()
        cachedCipher = CachedCipher(current, cipher)
        cipher
    }

    private fun wrappedKey(): String? = try {
        keyPrefs.getString(WRAPPED_AES_KEY_PREF, null)
    } catch (e: ClassCastException) {
        throw corrupt("wrapped AES key is not stored as base64 text", e)
    }

    private fun validateAlgorithmMarkers() {
        val savedKeyAlgorithm = configString(ALGORITHM_KEY_MARKER)
        val savedStorageAlgorithm = configString(ALGORITHM_STORAGE_MARKER)

        if ((savedKeyAlgorithm == null || savedStorageAlgorithm == null) &&
            dataPrefs.all.keys.any { it.startsWith(storageKeyPrefix()) }
        ) {
            throw unsupported("existing secure records are missing cipher markers")
        }
        if (savedKeyAlgorithm != null && normalizeKeyAlgorithm(savedKeyAlgorithm) != CURRENT_KEY_ALGORITHM) {
            throw unsupported("unsupported flutter_secure_storage key cipher '$savedKeyAlgorithm'")
        }
        if (savedStorageAlgorithm != null && normalizeStorageAlgorithm(savedStorageAlgorithm) != CURRENT_STORAGE_ALGORITHM) {
            throw unsupported("unsupported flutter_secure_storage storage cipher '$savedStorageAlgorithm'")
        }
    }

    private fun writeAlgorithmMarkersIfMissing() {
        if (!namespacedConfigPrefs.contains(ALGORITHM_KEY_MARKER) || !namespacedConfigPrefs.contains(ALGORITHM_STORAGE_MARKER)) {
            val committed = namespacedConfigPrefs.edit()
                .putString(ALGORITHM_KEY_MARKER, CURRENT_KEY_ALGORITHM)
                .putString(ALGORITHM_STORAGE_MARKER, CURRENT_STORAGE_ALGORITHM)
                .commit()
            if (!committed) throw storageUnavailable("could not write secure-storage algorithm markers")
        }
    }

    private fun normalizeKeyAlgorithm(marker: String): String? = when (marker) {
        CURRENT_KEY_ALGORITHM -> CURRENT_KEY_ALGORITHM
        REMOVED_RSA_PKCS1, AES_GCM_BIOMETRIC, AES_GCM_KEY_STORE -> null
        else -> null
    }

    private fun normalizeStorageAlgorithm(marker: String): String? = when (marker) {
        CURRENT_STORAGE_ALGORITHM, AES_GCM_BIOMETRIC -> CURRENT_STORAGE_ALGORITHM
        REMOVED_AES_CBC -> null
        else -> null
    }

    private fun configString(key: String): String? = try {
        namespacedConfigPrefs.getString(key, null) ?: legacyConfigPrefs.getString(key, null)
    } catch (e: ClassCastException) {
        throw corrupt("secure-storage algorithm marker '$key' is not a string", e)
    }

    // Called under keyInitializationLock, shared by all store instances in this process.
    private fun loadOrCreateWrappedAesKey(wrapped: String?): SecretKey {
        val keyStore = androidKeyStore()
        if (wrapped == null && dataPrefs.all.keys.any { it.startsWith(storageKeyPrefix()) }) {
            // A fresh key would make existing records permanently unreadable and
            // could split concurrent writers across different AES keys. Creation is
            // only legal for a genuinely empty namespace.
            throw keyUnavailable("wrapped AES key is missing while encrypted records exist")
        }
        val rsa = ensureRsaKey(keyStore, wrapped != null)
        if (wrapped != null) {
            val wrappedBytes = try {
                decodeBase64(wrapped)
            } catch (e: IllegalArgumentException) {
                throw corrupt("wrapped AES key is not valid base64", e)
            }
            return try {
                val unwrapped = rsa.unwrap(wrappedBytes, AES_KEY_ALGORITHM)
                unwrapped as? SecretKey ?: throw keyUnavailable("unwrapped AndroidKeyStore key is not AES")
            } catch (e: SecretStoreException) {
                throw e
            } catch (e: Exception) {
                throw keyUnavailable("wrapped AES key cannot be unwrapped by this AndroidKeyStore key", e)
            }
        }

        val keyBytes = ByteArray(AES_KEY_BYTES)
        SecureRandom().nextBytes(keyBytes)
        val secretKey = SecretKeySpec(keyBytes, AES_KEY_ALGORITHM)
        val encryptedKey = try {
            rsa.wrap(secretKey)
        } catch (e: Exception) {
            throw keyUnavailable("new AES key cannot be wrapped by AndroidKeyStore", e)
        }
        val committed = keyPrefs.edit()
            .putString(WRAPPED_AES_KEY_PREF, encodeBase64(encryptedKey))
            .commit()
        if (!committed) throw storageUnavailable("could not persist wrapped AES key")
        return secretKey
    }

    private fun androidKeyStore(): KeyStore = try {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    } catch (e: Exception) {
        throw keyUnavailable("AndroidKeyStore is unavailable", e)
    }

    private fun ensureRsaKey(keyStore: KeyStore, hasWrappedKey: Boolean): RsaOaepKeyCipher {
        val privateKey = try {
            keyStore.getKey(keyAlias, null)
        } catch (e: Exception) {
            throw keyUnavailable("cannot inspect AndroidKeyStore alias", e)
        }
        val certificate = try {
            keyStore.getCertificate(keyAlias)
        } catch (e: Exception) {
            throw keyUnavailable("cannot inspect AndroidKeyStore certificate", e)
        }

        if (privateKey is PrivateKey && certificate != null) {
            return RsaOaepKeyCipher(privateKey, certificate)
        }
        if (privateKey != null || certificate != null || hasWrappedKey) {
            // Generating a replacement here would make every existing secret unreadable.
            throw keyUnavailable("AndroidKeyStore RSA key is missing or incomplete while encrypted data exists")
        }

        try {
            val start = Calendar.getInstance()
            val end = Calendar.getInstance().apply { add(Calendar.YEAR, 25) }
            val generator = KeyPairGenerator.getInstance(RSA_KEY_ALGORITHM, ANDROID_KEYSTORE)
            generator.initialize(
                KeyGenParameterSpec.Builder(keyAlias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setCertificateSubject(X500Principal("CN=$keyAlias"))
                    .setDigests(KeyProperties.DIGEST_SHA256)
                    .setBlockModes(KeyProperties.BLOCK_MODE_ECB)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_RSA_OAEP)
                    .setCertificateSerialNumber(BigInteger.valueOf(1))
                    .setCertificateNotBefore(start.time)
                    .setCertificateNotAfter(end.time)
                    .build(),
            )
            generator.generateKeyPair()
        } catch (e: Exception) {
            throw keyUnavailable("cannot generate the AndroidKeyStore RSA key", e)
        }

        val generatedPrivate = try {
            keyStore.getKey(keyAlias, null) as? PrivateKey
        } catch (e: Exception) {
            throw keyUnavailable("cannot read the generated AndroidKeyStore RSA key", e)
        }
        val generatedCertificate = try {
            keyStore.getCertificate(keyAlias)
        } catch (e: Exception) {
            throw keyUnavailable("cannot read the generated AndroidKeyStore certificate", e)
        }
        if (generatedPrivate == null || generatedCertificate == null) {
            throw keyUnavailable("generated AndroidKeyStore RSA key is incomplete")
        }
        return RsaOaepKeyCipher(generatedPrivate, generatedCertificate)
    }

    private fun validSecretKey(key: String): String {
        require(key.isNotEmpty()) { "Secret key must not be empty" }
        return key
    }

    private fun storageKeyPrefix(): String = keyPrefix + "_"
    private fun storageKey(key: String): String = storageKeyPrefix() + key

    private class RsaOaepKeyCipher(
        private val privateKey: PrivateKey,
        private val certificate: Certificate,
    ) {
        fun wrap(key: Key): ByteArray {
            val cipher = rsaCipher()
            cipher.init(Cipher.WRAP_MODE, certificate.publicKey, oaepSpec())
            return cipher.wrap(key)
        }

        fun unwrap(wrappedKey: ByteArray, algorithm: String): Key {
            val cipher = rsaCipher()
            cipher.init(Cipher.UNWRAP_MODE, privateKey, oaepSpec())
            return cipher.unwrap(wrappedKey, algorithm, Cipher.SECRET_KEY)
        }

        private fun rsaCipher(): Cipher = Cipher.getInstance(RSA_TRANSFORMATION, RSA_WORKAROUND_PROVIDER)

        private fun oaepSpec(): OAEPParameterSpec = OAEPParameterSpec(
            "SHA-256",
            "MGF1",
            MGF1ParameterSpec.SHA1,
            PSource.PSpecified.DEFAULT,
        )
    }

    private class GcmRecordCipher(private val secretKey: SecretKey) {
        private val random = SecureRandom()

        fun encrypt(input: ByteArray): ByteArray {
            val iv = ByteArray(GCM_IV_BYTES)
            random.nextBytes(iv)
            val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            val payload = cipher.doFinal(input)
            return ByteArray(iv.size + payload.size).also { combined ->
                System.arraycopy(iv, 0, combined, 0, iv.size)
                System.arraycopy(payload, 0, combined, iv.size, payload.size)
            }
        }

        fun decrypt(input: ByteArray): ByteArray {
            require(input.size >= GCM_IV_BYTES) { "ciphertext shorter than GCM IV" }
            val iv = input.copyOfRange(0, GCM_IV_BYTES)
            val payload = input.copyOfRange(GCM_IV_BYTES, input.size)
            val cipher = Cipher.getInstance(GCM_TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(GCM_TAG_BITS, iv))
            return cipher.doFinal(payload)
        }
    }

    companion object {
        /** Serializes first-key creation across store instances in this process. */
        private val keyInitializationLock = Any()

        const val DATA_PREFS = "FlutterSecureStorage"
        const val KEY_STORAGE_PREFS = "FlutterSecureKeyStorage"
        const val LEGACY_CONFIG_PREFS = "FlutterSecureStorageConfiguration"
        const val DEFAULT_KEY_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIHNlY3VyZSBzdG9yYWdlCg"
        const val WRAPPED_AES_KEY_PREF = "AESVGhpcyBpcyB0aGUga2V5IGZvciBhIHNlY3VyZSBzdG9yYWdlIEFFUyBLZXkK"

        const val ALGORITHM_KEY_MARKER = "FlutterSecureSAlgorithmKey"
        const val ALGORITHM_STORAGE_MARKER = "FlutterSecureSAlgorithmStorage"
        const val CURRENT_KEY_ALGORITHM = "RSA_ECB_OAEPwithSHA_256andMGF1Padding"
        const val CURRENT_STORAGE_ALGORITHM = "AES_GCM_NoPadding"

        private const val REMOVED_RSA_PKCS1 = "RSA_ECB_PKCS1Padding"
        private const val REMOVED_AES_CBC = "AES_CBC_PKCS7Padding"
        private const val AES_GCM_BIOMETRIC = "AES_GCM_NoPadding_BIOMETRIC"
        private const val AES_GCM_KEY_STORE = "AES_GCM_NoPadding"

        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val RSA_WORKAROUND_PROVIDER = "AndroidKeyStoreBCWorkaround"
        private const val RSA_KEY_ALGORITHM = "RSA"
        private const val RSA_TRANSFORMATION = "RSA/ECB/OAEPPadding"
        private const val AES_KEY_ALGORITHM = "AES"
        private const val GCM_TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AES_KEY_BYTES = 16
        private const val GCM_IV_BYTES = 12
        private const val GCM_TAG_BITS = 128

        fun defaultKeyAlias(context: Context, storageNamespace: String? = null): String {
            val suffix = storageNamespace?.takeIf { it.isNotEmpty() }?.let { ".$it" } ?: ""
            return context.packageName + ".FlutterSecureStoragePluginKeyOAEP" + suffix
        }

        fun keyStoragePrefsName(storageNamespace: String?): String =
            storageNamespace?.takeIf { it.isNotEmpty() }?.let { "$KEY_STORAGE_PREFS:$it" } ?: KEY_STORAGE_PREFS

        fun configPrefsName(dataPrefsName: String): String =
            "FlutterSecureStorageConfiguration:$dataPrefsName"

        internal fun encodeBase64(value: ByteArray): String = AndroidBase64.encode(value)
        internal fun decodeBase64(value: String): ByteArray = AndroidBase64.decode(value)
    }
}

private fun unsupported(message: String): SecretStoreException =
    SecretStoreException(SecretStoreException.Reason.UNSUPPORTED_ALGORITHM, message)

private fun keyUnavailable(message: String, cause: Throwable? = null): SecretStoreException =
    SecretStoreException(SecretStoreException.Reason.KEY_UNAVAILABLE, message, cause)

private fun corrupt(message: String, cause: Throwable? = null): SecretStoreException =
    SecretStoreException(SecretStoreException.Reason.CORRUPT_DATA, message, cause)

private fun storageUnavailable(message: String, cause: Throwable? = null): SecretStoreException =
    SecretStoreException(SecretStoreException.Reason.STORAGE_UNAVAILABLE, message, cause)
