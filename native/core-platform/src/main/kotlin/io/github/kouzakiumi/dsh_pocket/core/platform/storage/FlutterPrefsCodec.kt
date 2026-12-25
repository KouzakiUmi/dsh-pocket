package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.io.ObjectStreamClass
import java.math.BigInteger
import org.json.JSONArray
import org.json.JSONException

/**
 * Wire codec used by flutter's shared_preferences Android plugin.
 *
 * Current writes use JSON string lists and a string-encoded double. Very old
 * installs can still contain Java-serialized string lists, SharedPreferences
 * string sets, or BigInteger strings; those are decoded here so an upgrade does
 * not silently lose settings.
 */
internal object FlutterPrefsCodec {
    const val LIST_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBhIGxpc3Qu"
    const val JSON_LIST_PREFIX = "$LIST_PREFIX!"
    const val DOUBLE_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBEb3VibGUu"
    const val BIG_INTEGER_PREFIX = "VGhpcyBpcyB0aGUgcHJlZml4IGZvciBCaWdJbnRlZ2Vy"

    fun decodeWire(key: String, wire: Any?): PrefsValue? = when (wire) {
        null -> null
        is Boolean -> PrefsValue.PrefsBoolean(wire)
        is Long -> PrefsValue.PrefsLong(wire)
        is Int -> PrefsValue.PrefsLong(wire.toLong())
        is Double -> PrefsValue.PrefsDouble(wire)
        is String -> decodeString(key, wire)
        is Set<*> -> decodeStringSet(key, wire)
        else -> throw PrefsTypeMismatchException(key, "shared_preferences value", wire.javaClass.name)
    }

    private fun decodeString(key: String, wire: String): PrefsValue = when {
        wire.startsWith(JSON_LIST_PREFIX) -> PrefsValue.PrefsStringList(decodeJsonStringList(key, wire))
        wire.startsWith(LIST_PREFIX) -> PrefsValue.PrefsStringList(decodeLegacyStringList(key, wire.substring(LIST_PREFIX.length)))
        wire.startsWith(BIG_INTEGER_PREFIX) -> decodeBigInteger(key, wire)
        wire.startsWith(DOUBLE_PREFIX) -> decodeDouble(key, wire)
        else -> PrefsValue.PrefsString(wire)
    }

    private fun decodeStringSet(key: String, wire: Set<*>): PrefsValue {
        val values = mutableListOf<String>()
        for (item in wire) {
            if (item !is String) {
                throw PrefsTypeMismatchException(key, "legacy string set", item?.javaClass?.name ?: "null")
            }
            values.add(item)
        }
        return PrefsValue.PrefsStringList(values)
    }

    private fun decodeDouble(key: String, wire: String): PrefsValue = try {
        PrefsValue.PrefsDouble(wire.substring(DOUBLE_PREFIX.length).toDouble())
    } catch (e: NumberFormatException) {
        throw PrefsFormatException(key, "bad legacy double", e)
    }

    private fun decodeBigInteger(key: String, wire: String): PrefsValue = try {
        PrefsValue.PrefsBigInteger(BigInteger(wire.substring(BIG_INTEGER_PREFIX.length), Character.MAX_RADIX))
    } catch (e: NumberFormatException) {
        throw PrefsFormatException(key, "bad legacy BigInteger", e)
    }

    fun encodeDouble(value: Double): String = DOUBLE_PREFIX + value.toString()

    fun encodeStringList(value: List<String>): String = JSON_LIST_PREFIX + encodeJsonStringList(value)

    fun reservedString(value: String): Boolean =
        value.startsWith(LIST_PREFIX) || value.startsWith(BIG_INTEGER_PREFIX) || value.startsWith(DOUBLE_PREFIX)

    fun encodeJsonStringList(value: List<String>): String {
        val array = JSONArray()
        value.forEach { array.put(it) }
        return array.toString()
    }

    fun decodeJsonStringList(key: String, wire: String): List<String> {
        val encoded = wire.substring(JSON_LIST_PREFIX.length)
        val array = try {
            JSONArray(encoded)
        } catch (e: JSONException) {
            throw PrefsFormatException(key, "bad JSON string list", e)
        }
        val values = ArrayList<String>(array.length())
        for (index in 0 until array.length()) {
            val item = try {
                array.get(index)
            } catch (e: JSONException) {
                throw PrefsFormatException(key, "bad JSON string list item", e)
            }
            if (item !is String) {
                throw PrefsFormatException(key, "JSON string list contains ${item?.javaClass?.name ?: "null"}")
            }
            values.add(item)
        }
        return values
    }

    fun encodeLegacyStringList(value: List<String>): String {
        val bytes = ByteArrayOutputStream()
        ObjectOutputStream(bytes).use { stream ->
            stream.writeObject(ArrayList(value))
            stream.flush()
        }
        return AndroidBase64.encode(bytes.toByteArray())
    }

    fun decodeLegacyStringList(key: String, encoded: String): List<String> {
        val bytes = try {
            AndroidBase64.decode(encoded)
        } catch (e: IllegalArgumentException) {
            throw PrefsFormatException(key, "bad serialized string list encoding", e)
        }
        val decoded = try {
            StringListObjectInputStream(ByteArrayInputStream(bytes)).use { it.readObject() }
        } catch (e: Exception) {
            if (e is PrefsFormatException) throw e
            throw PrefsFormatException(key, "bad serialized string list", e)
        }
        if (decoded !is List<*>) {
            throw PrefsFormatException(key, "serialized preference is not a list")
        }
        val values = ArrayList<String>(decoded.size)
        for (item in decoded) {
            if (item !is String) {
                throw PrefsFormatException(key, "serialized list contains ${item?.javaClass?.name ?: "null"}")
            }
            values.add(item)
        }
        return values
    }

    /** Same narrow object-input allow-list as the Flutter plugin: strings in ordinary ArrayLists only. */
    private class StringListObjectInputStream(input: InputStream) : ObjectInputStream(input) {
        override fun resolveClass(desc: ObjectStreamClass): Class<*> {
            val name = desc.name
            if (name !in ALLOWED_CLASSES) throw ClassNotFoundException(name)
            return super.resolveClass(desc)
        }

        private companion object {
            val ALLOWED_CLASSES = setOf(
                "java.util.Arrays\$ArrayList",
                "java.util.ArrayList",
                "java.lang.String",
                "[Ljava.lang.String;",
            )
        }
    }
}
