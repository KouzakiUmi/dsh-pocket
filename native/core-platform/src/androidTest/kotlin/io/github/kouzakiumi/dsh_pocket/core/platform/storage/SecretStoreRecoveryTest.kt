package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.security.KeyStore
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecretStoreRecoveryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val namespace = "pocket-test-${UUID.randomUUID()}"
    private val keys = FlutterSecureSecretStore.keyStoragePrefsName(namespace)
    private val config = FlutterSecureSecretStore.configPrefsName(namespace)
    private fun prefs(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun open() = FlutterSecureSecretStore(context, storageNamespace = namespace)

    @After fun removeFixture() {
        for (name in listOf(namespace, keys, config)) context.deleteSharedPreferences(name)
        val alias = FlutterSecureSecretStore.defaultKeyAlias(context, namespace)
        KeyStore.getInstance("AndroidKeyStore").apply { load(null) }.deleteEntry(alias)
    }

    @Test fun concurrentFirstWritesUseTheSameKey() = runBlocking {
        val expected = mapOf("one" to "first", "two" to "second")
        expected.map { (name, value) -> async { open().write(name, value) } }.awaitAll()
        assertEquals(expected, open().readAll())
    }

    @Test fun missingMarkersAreNotReconstructedOverExistingRecords() = runBlocking {
        val original = open()
        original.write("one", "first")
        val before = prefs(namespace).all.toMap()
        assertTrue(prefs(config).edit().clear().commit())
        for (store in listOf(open(), original)) {
            try {
                store.write("one", "replacement")
                fail("Expected an unsupported storage format")
            } catch (error: SecretStoreException) {
                assertEquals(SecretStoreException.Reason.UNSUPPORTED_ALGORITHM, error.reason)
            }
            assertTrue(prefs(config).all.isEmpty())
            assertEquals(before, prefs(namespace).all)
        }
    }

    @Test fun losingWrappedKeyMustNotReinitializeStorageOnReadOrWrite() = runBlocking {
        val original = open()
        original.write("one", "first")
        val records = prefs(namespace).all.toMap()
        val markers = prefs(config).all.toMap()
        assertTrue(prefs(keys).edit().remove(FlutterSecureSecretStore.WRAPPED_AES_KEY_PREF).commit())
        for (store in listOf(open(), original)) {
            for (write in listOf(false, true)) {
                try {
                    if (write) store.write("two", "second") else store.read("one")
                    fail("Expected unavailable wrapping material")
                } catch (error: SecretStoreException) {
                    assertEquals(SecretStoreException.Reason.KEY_UNAVAILABLE, error.reason)
                }
                assertFalse(prefs(keys).contains(FlutterSecureSecretStore.WRAPPED_AES_KEY_PREF))
                assertEquals(records, prefs(namespace).all)
                assertEquals(markers, prefs(config).all)
            }
        }
    }
}
