package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class FlutterSharedPrefsStoreInstrumentedTest {
    private lateinit var context: Context
    private lateinit var backing: SharedPreferences
    private lateinit var store: FlutterSharedPrefsStore

    @Before
    fun setUp() {
        context = InstrumentationRegistry.getInstrumentation().targetContext
        backing = context.getSharedPreferences(FlutterSharedPrefsStore.FILE_NAME, Context.MODE_PRIVATE)
        backing.edit().clear().commit()
        store = FlutterSharedPrefsStore(context)
    }

    @After
    fun tearDown() {
        backing.edit().clear().commit()
    }

    @Test
    fun writesUseFlutterSharedPreferencesFileAndFlutterPrefix() {
        assertTrue(store.putString("app_language", "zh"))

        assertEquals("zh", backing.getString("flutter.app_language", null))
        assertFalse(backing.contains("app_language"))
        assertEquals("zh", store.string("app_language"))
    }

    @Test
    fun typedRoundTripUsesLegacyWireTypes() {
        assertTrue(store.putBoolean("enabled", true))
        assertTrue(store.putLong("count", 42L))
        assertTrue(store.putDouble("chat_text_scale", 1.25))
        assertTrue(store.putStringList("names", listOf("alpha", "中文")))

        assertTrue(backing.getBoolean("flutter.enabled", false))
        assertEquals(42L, backing.getLong("flutter.count", 0L))
        assertEquals(FlutterPrefsCodec.DOUBLE_PREFIX + "1.25", backing.getString("flutter.chat_text_scale", null))
        assertEquals(
            FlutterPrefsCodec.JSON_LIST_PREFIX + "[\"alpha\",\"中文\"]",
            backing.getString("flutter.names", null),
        )

        assertEquals(true, store.boolean("enabled"))
        assertEquals(42L, store.long("count"))
        assertEquals(1.25, store.double("chat_text_scale")!!, 0.0)
        assertEquals(listOf("alpha", "中文"), store.stringList("names"))
    }

    @Test
    fun readsLegacyEncodedTypesAndNativeIntFallback() {
        val legacyListFixture = "rO0ABXNyABNqYXZhLnV0aWwuQXJyYXlMaXN0eIHSHZnHYZ0DAAFJAARzaXpleHAAAAACdwQAAAAC\ndAAHRmx1dHRlcnQABERhcnR4\n"
        backing.edit()
            .putString("flutter.chat_text_scale", FlutterPrefsCodec.DOUBLE_PREFIX + "1.5")
            .putString("flutter.names", FlutterPrefsCodec.LIST_PREFIX + legacyListFixture)
            .putString("flutter.large", FlutterPrefsCodec.BIG_INTEGER_PREFIX + "byw97um9s91dlz68tsi")
            .putInt("flutter.native_int", 7)
            .commit()

        assertEquals(1.5, store.double("chat_text_scale")!!, 0.0)
        assertEquals(listOf("Flutter", "Dart"), store.stringList("names"))
        assertEquals(
            PrefsValue.PrefsBigInteger(java.math.BigInteger("123456789012345678901234567890")),
            store.value("large"),
        )
        assertEquals(7L, store.long("native_int"))
    }

    @Test
    fun legacyStringSetMigratesOnReadLikeTheFlutterPlugin() {
        backing.edit().putStringSet("flutter.legacy_set", setOf("red", "blue")).commit()

        assertEquals(setOf("red", "blue"), store.stringList("legacy_set")?.toSet())
        val migrated = backing.getString("flutter.legacy_set", null)
        assertTrue(migrated!!.startsWith(FlutterPrefsCodec.LIST_PREFIX))
        assertFalse(migrated.startsWith(FlutterPrefsCodec.JSON_LIST_PREFIX))
        assertEquals(setOf("red", "blue"), store.stringList("legacy_set")?.toSet())
    }

    @Test
    fun malformedTypeDoesNotDecodeAsPlaintextString() {
        backing.edit().putString("flutter.bad_list", FlutterPrefsCodec.JSON_LIST_PREFIX + "[1]").commit()

        try {
            store.stringList("bad_list")
            org.junit.Assert.fail("malformed string list must fail")
        } catch (_: PrefsFormatException) {
            // Expected.
        }
    }

    @Test(expected = PrefsTypeMismatchException::class)
    fun wrongTypeThrowsInsteadOfReturningNull() {
        backing.edit().putBoolean("flutter.enabled", true).commit()
        store.string("enabled")
    }

    @Test(expected = IllegalArgumentException::class)
    fun callersCannotDoublePrefixKeys() {
        store.string("flutter.app_language")
    }

    @Test
    fun clearRemovesOnlyFlutterOwnedKeys() {
        backing.edit()
            .putString("native_owned", "keep")
            .putString("flutter.app_language", "en")
            .commit()

        assertTrue(store.clear())

        assertEquals("keep", backing.getString("native_owned", null))
        assertFalse(backing.contains("flutter.app_language"))
    }

    @Test
    fun appearanceFacadeReadsAndWritesLanguageThemeAndFonts() {
        val appearance = AppearancePrefs(store)

        assertEquals(AppLanguagePreference.SYSTEM, appearance.language())
        assertEquals(ThemeModePreference.SYSTEM, appearance.themeMode())
        assertTrue(appearance.setLanguage(AppLanguagePreference.ZH))
        assertTrue(appearance.setThemeMode(ThemeModePreference.DARK))
        assertTrue(appearance.setUiFont(UiFontPreference.SOURCE_HAN))
        assertTrue(appearance.setMonoFont(MonoFontPreference.MAPLE))
        assertTrue(appearance.setAccentCustomColor(0xFF112233L))

        val snapshot = appearance.snapshot()
        assertEquals(AppLanguagePreference.ZH, snapshot.language)
        assertEquals(ThemeModePreference.DARK, snapshot.themeMode)
        assertEquals(UiFontPreference.SOURCE_HAN, snapshot.uiFont)
        assertEquals(MonoFontPreference.MAPLE, snapshot.monoFont)
        assertEquals(0xFF112233L, snapshot.accentCustomColor)
        assertEquals("zh", backing.getString("flutter.app_language", null))
        assertEquals("dark", backing.getString("flutter.theme_mode", null))
    }

    @Test
    fun changesEmitLogicalKeyAndDecodedValue() = runBlocking {
        val registered = CompletableDeferred<Unit>()
        val observed = object : SharedPreferences by backing {
            override fun registerOnSharedPreferenceChangeListener(
                listener: SharedPreferences.OnSharedPreferenceChangeListener,
            ) {
                backing.registerOnSharedPreferenceChangeListener(listener)
                registered.complete(Unit)
            }
        }
        val testContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences = observed
        }
        val observingStore = FlutterSharedPrefsStore(testContext)
        val change = withTimeout(5_000) {
            val collecting = async { observingStore.changes(setOf("app_language")).first() }
            registered.await()
            assertTrue(store.putString("theme_mode", "light"))
            assertTrue(store.putString("app_language", "en"))
            collecting.await()
        }
        assertEquals(PrefsChange("app_language", PrefsValue.PrefsString("en")), change)
    }

    @Test
    fun removeDeletesOnlyRequestedWireKey() {
        assertTrue(store.putString("app_language", "ko"))
        assertTrue(store.remove("app_language"))

        assertFalse(backing.contains("flutter.app_language"))
        assertNull(store.string("app_language"))
    }
}
