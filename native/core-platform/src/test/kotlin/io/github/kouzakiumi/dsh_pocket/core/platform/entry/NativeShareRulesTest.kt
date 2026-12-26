package io.github.kouzakiumi.dsh_pocket.core.platform.entry

import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeShareRulesTest {
    @Test fun aTitleOnlyPrecedesOneBareHttpOrHttpsLink() {
        val title = "Article"
        for (url in listOf("https://example.com/a?b=1", "http://example.org", "HTTPS://example.com/#p")) {
            assertEquals("$title\n$url", NativeShareRules.composeText(url, title))
        }
        for (body in listOf(
            "", "See https://example.com", "https://a.test\n\nhttps://b.test", "https://a.test/Article",
            "ftp://a.test", "https:///no-host", "not a link",
        )) {
            assertEquals(body, NativeShareRules.composeText(body, title))
        }
    }

    @Test fun requiresLiteralExternalAuthoritiesAndRejectsCrossUserAndOwnProviderVariants() {
        fun authority(raw: String) = NativeShareRules.externalAuthority(raw, "sample.test")
        assertEquals("external.files", authority("content://external.files/document/a%2Fb?key=1"))
        for (raw in listOf(
            "file:///data/user/0/sample.test/private", "https://external.files/1", "content:///1",
            "content://sample.test/1", "content://SAMPLE.test.files/1", "content://sample%2etest.files/1",
            "content://io.github.kouzakiumi.dsh_pocket.documents/1", "content://0@external.files/1",
            "content://10%40external.files/1", "content://external.files;sample.test/1",
            "content://external.files:42/1", "content://external.files\\@sample.test/1",
            "content://external.files/1#fragment", "content://external.files/%xx",
            "content://external.files/" + "x".repeat(8192),
        )) {
            assertNull(raw, authority(raw))
        }
    }

    @Test fun displayNamesAreSingleComponentsAndTruncationKeepsSurrogatePairsIntact() {
        assertEquals("report__.pdf", NativeShareRules.safeName("../folder\\..report:\u202e.pdf"))
        assertEquals("shared", NativeShareRules.safeName(" .. "))
        val stem = "x".repeat(119)
        assertEquals(stem, NativeShareRules.safeName("$stem😀.jpg"))
        assertEquals("a😀", NativeShareRules.prefix("a😀b", 3))
        assertEquals("a", NativeShareRules.prefix("a😀b", 2))
    }

    @Test fun mimeParametersAndMixedCaseNamesCannotHideShareCodes() {
        assertEquals("image/*", NativeShareRules.mime(" IMAGE/* "))
        assertNull(NativeShareRules.mime("image/png\r\ninvalid"))
        val code = NativeShareRules.mime("Application/Vnd.Dshgo+Json; charset=UTF-8")
        assertTrue(NativeShareRules.isShareCode(null, code))
        assertTrue(NativeShareRules.isShareCode("payload.DSHGO. ", "text/plain"))
        assertFalse(NativeShareRules.isShareCode("payload.dshgo.txt", "text/plain"))
    }

    @Test fun readingAnUnknownSizeStopsAfterOneExtraByteAndDoesNotAcceptPartialData() = runBlocking {
        val bytes = byteArrayOf(1, 2, 3, 4)
        assertArrayEquals(bytes, NativeShareRules.readBytes(ByteArrayInputStream(bytes), 4))
        val large = ByteArrayInputStream(bytes)
        assertNull(NativeShareRules.readBytes(large, 2))
        assertEquals(1, large.available())
        assertNull(NativeShareRules.readBytes(ByteArrayInputStream(bytes), 0))
        assertNull(NativeShareRules.readBytes(ByteArrayInputStream(byteArrayOf()), 4))
        val noProgress = object : InputStream() {
            override fun read() = -1
            override fun read(buffer: ByteArray, offset: Int, length: Int) = 0
        }
        assertNull(NativeShareRules.readBytes(noProgress, 4))
    }
}
