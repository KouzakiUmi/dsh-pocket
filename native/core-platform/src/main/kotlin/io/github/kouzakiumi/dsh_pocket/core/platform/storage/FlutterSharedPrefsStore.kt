package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow

/**
 * SharedPreferences-backed implementation byte-compatible with the legacy
 * `shared_preferences` Android plugin store used by DSH Pocket 2.3.x.
 *
 * Construction is cheap; the XML file is opened lazily on first use so callers
 * can create the store before deciding which thread performs storage I/O.
 */
class FlutterSharedPrefsStore(
    context: Context,
    private val fileName: String = FILE_NAME,
) : PrefsStore {
    private val appContext = context.applicationContext ?: context
    private val backing: SharedPreferences by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        appContext.getSharedPreferences(fileName, Context.MODE_PRIVATE)
    }

    override fun contains(key: String): Boolean {
        validateLogicalPrefsKey(key)
        return backing.contains(wireKey(key))
    }

    override fun keys(): Set<String> = backing.all.keys.mapNotNull(::logicalKey).toSet()

    override fun value(key: String): PrefsValue? {
        validateLogicalPrefsKey(key)
        val fullKey = wireKey(key)
        if (!backing.contains(fullKey)) return null
        return decodeStored(key, fullKey, backing.all[fullKey])
    }

    override fun snapshot(): Map<String, PrefsValue> {
        val result = LinkedHashMap<String, PrefsValue>()
        for ((fullKey, wire) in backing.all) {
            val key = logicalKey(fullKey) ?: continue
            val decoded = decodeStored(key, fullKey, wire) ?: continue
            result[key] = decoded
        }
        return result
    }

    override fun boolean(key: String): Boolean? = typed<PrefsValue.PrefsBoolean>(key)?.value
    override fun long(key: String): Long? = typed<PrefsValue.PrefsLong>(key)?.value
    override fun double(key: String): Double? = typed<PrefsValue.PrefsDouble>(key)?.value
    override fun string(key: String): String? = typed<PrefsValue.PrefsString>(key)?.value
    override fun stringList(key: String): List<String>? = typed<PrefsValue.PrefsStringList>(key)?.values?.toList()

    override fun putBoolean(key: String, value: Boolean): Boolean = edit(key) { putBoolean(wireKey(key), value) }
    override fun putLong(key: String, value: Long): Boolean = edit(key) { putLong(wireKey(key), value) }
    override fun putDouble(key: String, value: Double): Boolean =
        edit(key) { putString(wireKey(key), FlutterPrefsCodec.encodeDouble(value)) }

    override fun putString(key: String, value: String): Boolean {
        require(!FlutterPrefsCodec.reservedString(value)) {
            "This string cannot be stored because it clashes with shared_preferences type prefixes"
        }
        return edit(key) { putString(wireKey(key), value) }
    }

    override fun putStringList(key: String, value: List<String>): Boolean =
        edit(key) { putString(wireKey(key), FlutterPrefsCodec.encodeStringList(value.toList())) }

    override fun remove(key: String): Boolean = edit(key) { remove(wireKey(key)) }

    override fun clear(): Boolean {
        val editor = backing.edit()
        for (fullKey in backing.all.keys) {
            if (fullKey.startsWith(KEY_PREFIX)) editor.remove(fullKey)
        }
        return editor.commit()
    }

    override fun changes(keys: Set<String>?): Flow<PrefsChange> {
        keys?.forEach(::validateLogicalPrefsKey)
        return callbackFlow {
            val listener = object : SharedPreferences.OnSharedPreferenceChangeListener {
                override fun onSharedPreferenceChanged(sharedPreferences: SharedPreferences?, fullKey: String?) {
                    val key = fullKey?.let(::logicalKey) ?: return
                    if (keys == null || key in keys) {
                        val read = runCatching { value(key) }
                        read.onSuccess { trySend(PrefsChange(key, it)) }
                        read.onFailure { close(it) }
                    }
                }
            }
            backing.registerOnSharedPreferenceChangeListener(listener)
            awaitClose { backing.unregisterOnSharedPreferenceChangeListener(listener) }
        }.buffer(Channel.UNLIMITED)
    }

    private inline fun <reified T : PrefsValue> typed(key: String): T? {
        val decoded = value(key) ?: return null
        if (decoded is T) return decoded
        throw PrefsTypeMismatchException(
            key = key,
            expected = T::class.simpleName ?: "requested type",
            actual = decoded::class.simpleName ?: decoded.javaClass.name,
        )
    }

    private inline fun edit(key: String, body: SharedPreferences.Editor.() -> Unit): Boolean {
        validateLogicalPrefsKey(key)
        val editor = backing.edit()
        editor.body()
        return editor.commit()
    }

    private fun decodeStored(key: String, fullKey: String, wire: Any?): PrefsValue? {
        val decoded = FlutterPrefsCodec.decodeWire(key, wire) ?: return null
        if (wire is Set<*> && decoded is PrefsValue.PrefsStringList) {
            // shared_preferences historically wrote StringSet before the typed-list
            // encoding existed. The Flutter plugin migrates on first read; do the
            // same so an upgrade does not strand this old type.
            backing.edit()
                .remove(fullKey)
                .putString(
                    fullKey,
                    FlutterPrefsCodec.LIST_PREFIX + FlutterPrefsCodec.encodeLegacyStringList(decoded.values),
                )
                .apply()
        }
        return decoded
    }

    private fun wireKey(key: String): String = KEY_PREFIX + key

    private fun logicalKey(fullKey: String): String? =
        fullKey.takeIf { it.startsWith(KEY_PREFIX) }?.substring(KEY_PREFIX.length)

    companion object {
        const val FILE_NAME = "FlutterSharedPreferences"
        const val KEY_PREFIX = "flutter."
    }
}
