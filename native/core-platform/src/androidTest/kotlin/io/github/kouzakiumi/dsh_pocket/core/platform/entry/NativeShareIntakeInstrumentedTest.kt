package io.github.kouzakiumi.dsh_pocket.core.platform.entry

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.Parcelable
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NativeShareIntakeInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val source = Provider()
    private val photo = Uri.parse("content://external.files/photo")
    private val document = Uri.parse("content://external.files/document")

    private fun share(vararg uris: Uri) = Intent(Intent.ACTION_SEND_MULTIPLE)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris.toList()))

    @Test fun realIntentIgnoresHistoryEmptyAndNonSharesAndComposesBrowserTitles() = runBlocking {
        val intent = Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_SUBJECT, "  Heading  ")
        assertNull(NativeShareIntake.read(context, intent))
        intent.putExtra(Intent.EXTRA_TEXT, "  https://example.org  ")
        assertEquals("Heading\nhttps://example.org", NativeShareIntake.read(context, intent)?.text)
        intent.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        assertNull(NativeShareIntake.read(context, intent))
        assertNull(NativeShareIntake.read(context, Intent(Intent.ACTION_VIEW).putExtra(Intent.EXTRA_TEXT, "text")))
    }

    @Test fun aSenderFlagIsNotARealUriGrant() = runBlocking {
        val share = checkNotNull(NativeShareIntake.read(context, share(document)))
        assertEquals(IncomingShare("", emptyList(), 1), share)
        assertNull(NativeShareIntake.readFile(context, document, 32))
    }

    @Test fun multipleTextAndStreamsKeepOrderWithoutReadingMirroredClipDataAgain() = runBlocking {
        val intent = share(document, photo, photo)
            .putCharSequenceArrayListExtra(Intent.EXTRA_TEXT, arrayListOf<CharSequence>("  first  ", " ", "last"))
            .putExtra(Intent.EXTRA_SUBJECT, "irrelevant")
        intent.clipData = ClipData.newRawUri(null, photo)
        val share = checkNotNull(NativeShareIntake.read(source, intent))
        assertEquals(IncomingShare("first\n\nlast", listOf(photo), 1, listOf(document)), share)
        assertEquals(listOf(document, photo), source.queried)
        assertEquals(0, source.opened)
        assertFalse(source.onMain)
    }

    @Test fun singleStreamAndClipFallbackKeepTextButNeverResolveNestedIntents() = runBlocking {
        val intent = Intent(Intent.ACTION_SEND).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        intent.clipData = ClipData.newPlainText(null, "a caption").apply {
            addItem(ClipData.Item(photo))
            addItem(ClipData.Item(Intent(Intent.ACTION_VIEW)))
        }
        assertEquals(
            IncomingShare("a caption", listOf(photo), 1),
            NativeShareIntake.read(source, intent),
        )
        val single = Intent(Intent.ACTION_SEND).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_STREAM, document).putExtra(Intent.EXTRA_SUBJECT, "report.pdf")
        assertEquals(IncomingShare("", emptyList(), 0, listOf(document)), NativeShareIntake.read(source, single))
    }

    @Test fun forgedExtrasDoNotDiscardValidSiblingsOrOpenPrivateUris() = runBlocking {
        val intent = Intent(Intent.ACTION_SEND_MULTIPLE)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            .putExtra(Intent.EXTRA_TEXT, 42)
            .putExtra(Intent.EXTRA_SUBJECT, photo)
            .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf<Parcelable>(
                Intent(), Uri.parse("file:///private"), Uri.parse("content://example.pocket.files/1"),
                Uri.parse("content://0@external.files/1"), Uri.parse("content://same.uid/1"),
                Uri.parse("content://external.files/failure"), document,
            ))
        val share = checkNotNull(NativeShareIntake.read(source, intent))
        assertEquals(IncomingShare("", emptyList(), 8, listOf(document)), share)
        assertEquals(listOf(Uri.parse("content://external.files/failure"), document), source.queried)
        assertEquals(0, source.opened)
    }

    @Test fun boundsTheCombinedAttachmentCountAndAvoidsSplittingTextSurrogates() = runBlocking {
        val files = (1..12).map { Uri.parse("content://external.files/$it") }
        val stem = "a".repeat(NativeShareRules.MaxTextChars - 1)
        val intent = share(photo, *files.toTypedArray()).putExtra(Intent.EXTRA_TEXT, "$stem😀tail")
        val share = checkNotNull(NativeShareIntake.read(source, intent))
        assertEquals(stem, share.text)
        assertEquals(listOf(photo), share.images)
        assertEquals(files.take(8), share.files)
        assertEquals(5, share.skipped)
        assertEquals(9, source.queried.size)
    }

    @Test fun theReadRequestAndCurrentGrantAreBothRequiredBeforeInspectingAttachments() = runBlocking {
        val intent = share(photo)
        intent.flags = 0
        assertEquals(1, NativeShareIntake.read(source, intent)?.skipped)
        source.granted = false
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        assertEquals(1, NativeShareIntake.read(source, intent)?.skipped)
        assertTrue(source.queried.isEmpty())
    }

    @Test fun grantRevokedDuringTheMetadataQueryPreventsOpeningTheFile() = runBlocking {
        source.revokeOnQuery = true
        assertNull(NativeShareIntake.readFile(source, document, 4))
        assertEquals(listOf(document), source.queried)
        assertEquals(0, source.opened)
    }

    @Test fun shareCodesAndLargeFilesCannotBeSmuggledIntoEitherAttachmentList() = runBlocking {
        val blocked = listOf("archive.dshgo", "named", "code", "oversize")
            .map { Uri.parse("content://external.files/$it") }
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(blocked[1], "application/octet-stream")
        assertNull(NativeShareIntake.read(source, view))
        assertTrue(source.queried.isEmpty())
        view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION).putExtra(Intent.EXTRA_STREAM, blocked[1])
        for (intent in listOf(view, send, share(blocked[1]))) {
            assertEquals(IncomingShare("", emptyList(), 0, shareCode = blocked[1]), NativeShareIntake.read(source, intent))
        }
        assertFalse(source.onMain)
        assertEquals(IncomingShare("", emptyList(), 4), NativeShareIntake.read(source, share(*blocked.toTypedArray())))
        for (uri in blocked) assertNull(NativeShareIntake.readFile(source, uri, Int.MAX_VALUE))
        assertEquals(0, source.opened)
        assertNull(NativeShareIntake.readFile(source, document, 4, shareCode = true))
        assertNull(NativeShareIntake.readFile(source, blocked[1], 3, shareCode = true))
        assertArrayEquals(source.bytes, NativeShareIntake.readFile(source, blocked[2], 4, shareCode = true)?.bytes)
        source.revokeOnQuery = true
        assertNull(NativeShareIntake.readFile(source, blocked[1], 4, shareCode = true))
    }

    @Test fun confirmedReadsRecheckAccessSanitizeNamesAndCloseStreamsEvenWhenSizeWasUnderstated() = runBlocking {
        assertEquals(listOf(document), NativeShareIntake.read(source, share(document))?.files)
        source.granted = false
        assertNull(NativeShareIntake.readFile(source, document, 4))
        source.granted = true
        assertNull(NativeShareIntake.readFile(source, Uri.parse("file:///private"), 4))
        assertNull(NativeShareIntake.readFile(source, Uri.parse("content://same.uid/1"), 4))
        assertNull(NativeShareIntake.readFile(source, document, 0))
        assertEquals(0, source.opened)
        assertNull(NativeShareIntake.readFile(source, document, 3))
        val file = checkNotNull(NativeShareIntake.readFile(source, document, 4))
        assertEquals("report.pdf", file.name)
        assertEquals("application/pdf", file.mime)
        assertArrayEquals(source.bytes, file.bytes)
        assertEquals("image/png", NativeShareIntake.readFile(source, photo, 4)?.mime)
        assertEquals(3, source.opened)
        assertEquals(source.opened, source.closed)
        assertFalse(source.onMain)
    }

    private class Provider : ShareSource {
        override val packageName = "example.pocket"
        val queried = mutableListOf<Uri>()
        val bytes = byteArrayOf(1, 2, 3, 4)
        var granted = true
        var revokeOnQuery = false
        var opened = 0
        var closed = 0
        var onMain = false

        override fun hasReadGrant(uri: Uri) = granted
        override fun isExternalProvider(authority: String) = authority == "external.files"
        override fun describe(uri: Uri): ShareMetadata {
            onMain = onMain || Looper.myLooper() === Looper.getMainLooper()
            queried += uri
            if (revokeOnQuery) granted = false
            return when (uri.lastPathSegment) {
                "photo" -> ShareMetadata("photo.png", "IMAGE/PNG", null)
                "code" -> ShareMetadata("pic.png", "application/vnd.dshgo+json", null)
                "named" -> ShareMetadata("payload.DSHGO", "image/png", null)
                "oversize" -> ShareMetadata("large.bin", null, NativeShareRules.MaxFileBytes + 1L)
                "failure" -> throw SecurityException("revoked")
                else -> ShareMetadata("../../report.pdf", "application/pdf", 1L)
            }
        }

        override fun open(uri: Uri): InputStream {
            onMain = onMain || Looper.myLooper() === Looper.getMainLooper()
            opened++
            return object : ByteArrayInputStream(bytes) {
                override fun close() {
                    closed++
                    super.close()
                }
            }
        }
    }
}
