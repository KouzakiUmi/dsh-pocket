package io.github.kouzakiumi.dsh_pocket.nativeclient

import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.BigInteger

private val LONG_MIN_BIG: BigInteger = BigInteger.valueOf(Long.MIN_VALUE)
private val LONG_MAX_BIG: BigInteger = BigInteger.valueOf(Long.MAX_VALUE)
private val LONG_MIN_DEC: BigDecimal = BigDecimal.valueOf(Long.MIN_VALUE)
private val LONG_MAX_DEC: BigDecimal = BigDecimal.valueOf(Long.MAX_VALUE)

// Tolerant readers shared by the native DSH client parsers. Like the Dart
// client, a newer Host adding fields or events must never make parsing throw:
// unexpected shapes degrade to null / defaults.

internal fun jsonObject(value: Any?): JSONObject? = when (value) {
    is JSONObject -> value
    else -> null
}

internal fun jsonArray(value: Any?): JSONArray? = when (value) {
    is JSONArray -> value
    else -> null
}

internal fun jObj(json: JSONObject?, key: String): JSONObject? {
    val value = json?.opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return value as? JSONObject
}

internal fun jArr(json: JSONObject?, key: String): JSONArray? {
    val value = json?.opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return value as? JSONArray
}

internal fun jStr(json: JSONObject?, key: String): String? {
    val value = json?.opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return value as? String
}

internal fun jBool(json: JSONObject?, key: String): Boolean? {
    val value = json?.opt(key) ?: return null
    if (value == JSONObject.NULL) return null
    return value as? Boolean
}

internal fun jInt(json: JSONObject?, key: String): Int? = asInt(json?.opt(key))

internal fun jLong(json: JSONObject?, key: String): Long? = asLong(json?.opt(key))

internal fun jDouble(json: JSONObject?, key: String): Double? = when (val value = json?.opt(key)) {
    is Number -> value.toDouble()
    else -> null
}

internal fun asInt(value: Any?): Int? = when (value) {
    is Int -> value
    is Long -> if (value in Int.MIN_VALUE..Int.MAX_VALUE) value.toInt() else null
    is Short -> value.toInt()
    is Byte -> value.toInt()
    is Float -> {
        val d = value.toDouble()
        if (d.isFinite() && d == Math.floor(d) && d >= Int.MIN_VALUE && d <= Int.MAX_VALUE) d.toInt() else null
    }
    is Double -> if (value.isFinite() && value == Math.floor(value) &&
        value >= Int.MIN_VALUE && value <= Int.MAX_VALUE
    ) value.toInt() else null
    is Number -> asInt(value.toDouble())
    else -> null
}

internal fun asLong(value: Any?): Long? = when (value) {
    is Long -> value
    is Int -> value.toLong()
    is Short -> value.toLong()
    is Byte -> value.toLong()
    is BigInteger -> if (value >= LONG_MIN_BIG && value <= LONG_MAX_BIG) value.toLong() else null
    is BigDecimal -> if (value >= LONG_MIN_DEC && value <= LONG_MAX_DEC) {
        try {
            value.longValueExact()
        } catch (_: ArithmeticException) {
            null
        }
    } else null
    is Float -> {
        val d = value.toDouble()
        if (d.isFinite() && d == Math.floor(d) &&
            d >= Long.MIN_VALUE.toDouble() && d < Long.MAX_VALUE.toDouble()
        ) d.toLong() else null
    }
    is Double -> if (value.isFinite() && value == Math.floor(value) &&
        value >= Long.MIN_VALUE.toDouble() && value < Long.MAX_VALUE.toDouble()
    ) value.toLong() else null
    is Number -> asLong(value.toDouble())
    else -> null
}

internal fun asString(value: Any?): String? = value as? String

internal fun asBool(value: Any?): Boolean? = value as? Boolean

internal fun arrayItems(array: JSONArray?): List<Any?> {
    if (array == null) return emptyList()
    val out = ArrayList<Any?>(array.length())
    for (i in 0 until array.length()) out.add(array.opt(i))
    return out
}

internal fun stringList(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    val out = ArrayList<String>(array.length())
    for (i in 0 until array.length()) {
        val value = array.opt(i)
        if (value is String) out.add(value)
    }
    return out
}

internal fun objectList(array: JSONArray?): List<JSONObject> {
    if (array == null) return emptyList()
    val out = ArrayList<JSONObject>(array.length())
    for (i in 0 until array.length()) {
        val value = array.opt(i)
        if (value is JSONObject) out.add(value)
    }
    return out
}

internal fun decodeJsonObject(text: String): JSONObject? {
    return try {
        JSONObject(text)
    } catch (_: Throwable) {
        null
    }
}

internal fun decodeJson(text: String): Any? {
    val trimmed = text.trim()
    if (trimmed.isEmpty()) return null
    return try {
        if (trimmed.startsWith("{")) JSONObject(trimmed)
        else if (trimmed.startsWith("[")) JSONArray(trimmed)
        else null
    } catch (_: Throwable) {
        null
    }
}

internal fun emptyObject(): JSONObject = JSONObject()
