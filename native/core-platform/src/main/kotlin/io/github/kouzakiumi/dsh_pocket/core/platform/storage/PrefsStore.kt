package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import java.math.BigInteger
import kotlinx.coroutines.flow.Flow

/** A decoded value in the shared_preferences wire format. */
sealed interface PrefsValue {
    val value: Any

    data class PrefsBoolean(override val value: Boolean) : PrefsValue
    data class PrefsLong(override val value: Long) : PrefsValue
    data class PrefsDouble(override val value: Double) : PrefsValue
    data class PrefsString(override val value: String) : PrefsValue
    data class PrefsStringList(val values: List<String>) : PrefsValue {
        override val value: Any get() = values
    }

    /** Legacy shared_preferences output for integers too large for a JVM long. */
    data class PrefsBigInteger(override val value: BigInteger) : PrefsValue
}

/** A best-effort change notification. [key] is the unprefixed Dart-side key. */
data class PrefsChange(val key: String, val value: PrefsValue?)

class PrefsTypeMismatchException(
    val key: String,
    val expected: String,
    val actual: String,
    cause: Throwable? = null,
) : ClassCastException("Preference '$key' is $actual, not $expected") {
    init {
        if (cause != null) initCause(cause)
    }
}

/** The stored representation for [key] is malformed or hostile input cannot be decoded safely. */
class PrefsFormatException(
    val key: String,
    message: String,
    cause: Throwable? = null,
) : Exception("Preference '$key' is malformed: $message", cause)

/**
 * Typed access to the app's legacy shared_preferences keys.
 *
 * Keys are the unprefixed keys used by Dart (`app_language`, `theme_mode`, …).
 * Implementations owning the Flutter compatibility format add `flutter.` at the
 * storage boundary; callers must never include that prefix themselves.
 */
interface PrefsStore {
    fun contains(key: String): Boolean
    fun keys(): Set<String>
    fun value(key: String): PrefsValue?
    fun snapshot(): Map<String, PrefsValue>

    fun boolean(key: String): Boolean?
    fun long(key: String): Long?
    fun double(key: String): Double?
    fun string(key: String): String?
    fun stringList(key: String): List<String>?

    /** Writes durably and returns the underlying SharedPreferences commit result. */
    fun putBoolean(key: String, value: Boolean): Boolean
    fun putLong(key: String, value: Long): Boolean
    fun putDouble(key: String, value: Double): Boolean
    fun putString(key: String, value: String): Boolean
    fun putStringList(key: String, value: List<String>): Boolean
    fun remove(key: String): Boolean

    /** Clears only keys owned by the compatibility store, not unrelated entries in the same file. */
    fun clear(): Boolean

    /**
     * Emits after a stored key changes. The flow does not emit the initial value;
     * read a snapshot first when seeding UI state.
     */
    fun changes(keys: Set<String>? = null): Flow<PrefsChange>
}

internal fun validateLogicalPrefsKey(key: String) {
    require(!key.startsWith(FlutterSharedPrefsStore.KEY_PREFIX)) {
        "Pass the unprefixed Dart-side preference key, not '$key'"
    }
}
