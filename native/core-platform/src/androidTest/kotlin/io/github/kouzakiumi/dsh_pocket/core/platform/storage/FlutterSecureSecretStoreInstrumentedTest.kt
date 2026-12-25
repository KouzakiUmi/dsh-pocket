package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.security.PrivateKey
import java.security.spec.MGF1ParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlutterSecureSecretStoreInstrumentedTest {
    private lateinit var context: Context

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        clearDefaultScope()
        clearTestNamespace()
    }

    @After
    fun tearDown() {
        clearDefaultScope()
        clearTestNamespace()
    }

    @Test
    fun writeReadRoundTripUsesFlutterSecureStorageWireFormat() = runBlocking {
        val store = FlutterSecureSecretStore(context)
        val secret = "sk-test-秘密-🍋"
        store.write("deepseek_api_key", secret)

        val dataPrefs = context.getSharedPreferences(FlutterSecureSecretStore.DATA_PREFS, Context.MODE_PRIVATE)
        val wireKey = FlutterSecureSecretStore.DEFAULT_KEY_PREFIX + "_deepseek_api_key"
        assertTrue(dataPrefs.contains(wireKey))
        val ciphertext = dataPrefs.getString(wireKey, null)!!
        assertNotEquals(secret, ciphertext)
        assertFalse(ciphertext.contains("sk-test"))

        // Independently unwrap/decrypt with the exact flutter_secure_storage v11
        // default wire format instead of relying on SecretStore's own read path.
        assertEquals(secret, independentlyDecrypt(ciphertext, FlutterSecureSecretStore.defaultKeyAlias(context)))

        assertTrue(store.contains("deepseek_api_key"))
        assertEquals(secret, store.read("deepseek_api_key"))
        assertEquals(mapOf("deepseek_api_key" to secret), store.readAll())

        val config = context.getSharedPreferences(
            FlutterSecureSecretStore.configPrefsName(FlutterSecureSecretStore.DATA_PREFS),
            Context.MODE_PRIVATE,
        )
        assertEquals(FlutterSecureSecretStore.CURRENT_KEY_ALGORITHM, config.getString(FlutterSecureSecretStore.ALGORITHM_KEY_MARKER, null))
        assertEquals(FlutterSecureSecretStore.CURRENT_STORAGE_ALGORITHM, config.getString(FlutterSecureSecretStore.ALGORITHM_STORAGE_MARKER, null))

        store.delete("deepseek_api_key")
        assertNull(store.read("deepseek_api_key"))
        assertFalse(dataPrefs.contains(wireKey))
    }

    @Test
    fun corruptedCiphertextFailsClosedAndIsNotDeletedAutomatically() = runBlocking {
        val store = FlutterSecureSecretStore(context, storageNamespace = TEST_NAMESPACE)
        store.write("deepseek_api_key", "must-not-leak")

        val dataPrefs = context.getSharedPreferences(TEST_NAMESPACE, Context.MODE_PRIVATE)
        val wireKey = FlutterSecureSecretStore.DEFAULT_KEY_PREFIX + "_deepseek_api_key"
        val corrupted = Base64.getEncoder().encodeToString(ByteArray(12 + 16 + 3) { 0x42 })
        dataPrefs.edit().putString(wireKey, corrupted).commit()

        try {
            store.read("deepseek_api_key")
            fail("corrupted ciphertext must not read as plaintext or disappear silently")
        } catch (e: SecretStoreException) {
            assertEquals(SecretStoreException.Reason.CORRUPT_DATA, e.reason)
        }
        assertEquals(corrupted, dataPrefs.getString(wireKey, null))
    }

    @Test
    fun removedLegacyAlgorithmFailsClosedWithoutPlaintextFallback() = runBlocking {
        val config = context.getSharedPreferences(
            FlutterSecureSecretStore.configPrefsName(TEST_NAMESPACE),
            Context.MODE_PRIVATE,
        )
        config.edit()
            .putString(FlutterSecureSecretStore.ALGORITHM_KEY_MARKER, "RSA_ECB_PKCS1Padding")
            .putString(FlutterSecureSecretStore.ALGORITHM_STORAGE_MARKER, "AES_CBC_PKCS7Padding")
            .commit()

        val store = FlutterSecureSecretStore(context, storageNamespace = TEST_NAMESPACE)
        try {
            store.write("deepseek_api_key", "must-not-fallback")
            fail("removed legacy algorithms must not be rewritten or read through a plaintext fallback")
        } catch (e: SecretStoreException) {
            assertEquals(SecretStoreException.Reason.UNSUPPORTED_ALGORITHM, e.reason)
        }

        val dataPrefs = context.getSharedPreferences(TEST_NAMESPACE, Context.MODE_PRIVATE)
        assertFalse(dataPrefs.contains(FlutterSecureSecretStore.DEFAULT_KEY_PREFIX + "_deepseek_api_key"))
    }

    @Test
    fun namespacedSecretsAreIsolatedByReadAll() = runBlocking {
        val store = FlutterSecureSecretStore(context, storageNamespace = TEST_NAMESPACE)
        val remote = NamespacedSecretStore(store, "remote.")
        remote.write("ssh.password", "remote-secret")
        store.write("deepseek_api_key", "api-secret")

        assertEquals(mapOf("ssh.password" to "remote-secret"), remote.readAll())
        assertEquals(
            mapOf("remote.ssh.password" to "remote-secret", "deepseek_api_key" to "api-secret"),
            store.readAll(),
        )
    }

    private fun independentlyDecrypt(ciphertext: String, alias: String): String {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val privateKey = keyStore.getKey(alias, null) as PrivateKey
        val keyPrefs = context.getSharedPreferences(FlutterSecureSecretStore.KEY_STORAGE_PREFS, Context.MODE_PRIVATE)
        val wrappedKey = Base64.getMimeDecoder().decode(
            keyPrefs.getString(FlutterSecureSecretStore.WRAPPED_AES_KEY_PREF, null)!!,
        )
        val rsa = Cipher.getInstance("RSA/ECB/OAEPPadding", "AndroidKeyStoreBCWorkaround")
        rsa.init(
            Cipher.UNWRAP_MODE,
            privateKey,
            OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA1, PSource.PSpecified.DEFAULT),
        )
        val aesKey = rsa.unwrap(wrappedKey, "AES", Cipher.SECRET_KEY)

        val combined = Base64.getMimeDecoder().decode(ciphertext)
        val iv = combined.copyOfRange(0, 12)
        val payload = combined.copyOfRange(12, combined.size)
        val aes = Cipher.getInstance("AES/GCM/NoPadding")
        aes.init(Cipher.DECRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
        return String(aes.doFinal(payload), Charsets.UTF_8)
    }

    private fun clearDefaultScope() {
        clearFiles(
            FlutterSecureSecretStore.DATA_PREFS,
            FlutterSecureSecretStore.KEY_STORAGE_PREFS,
            FlutterSecureSecretStore.configPrefsName(FlutterSecureSecretStore.DATA_PREFS),
            FlutterSecureSecretStore.LEGACY_CONFIG_PREFS,
        )
        deleteAlias(FlutterSecureSecretStore.defaultKeyAlias(context))
    }

    private fun clearTestNamespace() {
        clearFiles(
            TEST_NAMESPACE,
            FlutterSecureSecretStore.keyStoragePrefsName(TEST_NAMESPACE),
            FlutterSecureSecretStore.configPrefsName(TEST_NAMESPACE),
        )
        deleteAlias(FlutterSecureSecretStore.defaultKeyAlias(context, TEST_NAMESPACE))
    }

    private fun clearFiles(vararg names: String) {
        for (name in names) {
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
    }

    private fun deleteAlias(alias: String) {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        keyStore.deleteEntry(alias)
    }

    private companion object {
        const val TEST_NAMESPACE = "core-platform-secret-test"
    }
}
