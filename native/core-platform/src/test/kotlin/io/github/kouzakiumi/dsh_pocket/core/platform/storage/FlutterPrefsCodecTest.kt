package io.github.kouzakiumi.dsh_pocket.core.platform.storage

import java.math.BigInteger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlutterPrefsCodecTest {
    @Test
    fun currentStringListWireFormatIsJsonWithFlutterPrefix() {
        val encoded = FlutterPrefsCodec.encodeStringList(listOf("one", "two"))
        assertEquals(FlutterPrefsCodec.JSON_LIST_PREFIX + "[\"one\",\"two\"]", encoded)
        assertEquals(listOf("one", "two"), FlutterPrefsCodec.decodeJsonStringList("key", encoded))
    }

    @Test
    fun jsonStringListRoundTripsEscapesUnicodeAndEmptyStrings() {
        val values = listOf("", "quote \" slash \\", " newline\n", "中文", "emoji 🍋")
        val decoded = FlutterPrefsCodec.decodeJsonStringList(
            "key",
            FlutterPrefsCodec.encodeStringList(values),
        )
        assertEquals(values, decoded)
    }

    @Test
    fun legacySerializedStringListDecodesFlutterPluginFixture() {
        // Exact upstream bytes: ObjectOutputStream for ["Flutter", "Dart"], then
        // android.util.Base64 DEFAULT (LF at column 76 and a trailing LF).
        val fixture = "rO0ABXNyABNqYXZhLnV0aWwuQXJyYXlMaXN0eIHSHZnHYZ0DAAFJAARzaXpleHAAAAACdwQAAAAC\ndAAHRmx1dHRlcnQABERhcnR4\n"
        val wire = FlutterPrefsCodec.LIST_PREFIX + fixture
        assertEquals(
            PrefsValue.PrefsStringList(listOf("Flutter", "Dart")),
            FlutterPrefsCodec.decodeWire("names", wire),
        )
    }

    @Test
    fun legacySerializedStringListRoundTrips() {
        val values = listOf("alpha", "", "中文")
        val encoded = FlutterPrefsCodec.encodeLegacyStringList(values)
        assertEquals(values, FlutterPrefsCodec.decodeLegacyStringList("key", encoded))
    }

    @Test
    fun legacySerializedStringListEncodingMatchesAndroidBase64Default() {
        assertEquals(
            "rO0ABXNyABNqYXZhLnV0aWwuQXJyYXlMaXN0eIHSHZnHYZ0DAAFJAARzaXpleHAAAAACdwQAAAAC\ndAAHRmx1dHRlcnQABERhcnR4\n",
            FlutterPrefsCodec.encodeLegacyStringList(listOf("Flutter", "Dart")),
        )
    }

    @Test
    fun legacyDoubleAndBigIntegerDecode() {
        assertEquals(
            PrefsValue.PrefsDouble(1.25),
            FlutterPrefsCodec.decodeWire("scale", FlutterPrefsCodec.DOUBLE_PREFIX + "1.25"),
        )
        assertEquals(
            PrefsValue.PrefsBigInteger(BigInteger("123456789012345678901234567890")),
            FlutterPrefsCodec.decodeWire("large", FlutterPrefsCodec.BIG_INTEGER_PREFIX + "byw97um9s91dlz68tsi"),
        )
    }

    @Test
    fun plainStringsDecodeAsStrings() {
        assertEquals(PrefsValue.PrefsString("system"), FlutterPrefsCodec.decodeWire("app_language", "system"))
    }

    @Test
    fun reservedPrefixesAreRejectedForPlainStringWrites() {
        assertTrue(FlutterPrefsCodec.reservedString(FlutterPrefsCodec.LIST_PREFIX + "abc"))
        assertTrue(FlutterPrefsCodec.reservedString(FlutterPrefsCodec.DOUBLE_PREFIX + "1"))
        assertTrue(FlutterPrefsCodec.reservedString(FlutterPrefsCodec.BIG_INTEGER_PREFIX + "1"))
        assertFalse(FlutterPrefsCodec.reservedString("ordinary"))
    }

    @Test(expected = PrefsFormatException::class)
    fun malformedJsonStringListFailsClosed() {
        FlutterPrefsCodec.decodeJsonStringList("key", FlutterPrefsCodec.JSON_LIST_PREFIX + "[1]")
    }

    @Test(expected = PrefsFormatException::class)
    fun malformedSerializedStringListFailsClosed() {
        FlutterPrefsCodec.decodeLegacyStringList("key", "not-valid-base64!!!")
    }
}
