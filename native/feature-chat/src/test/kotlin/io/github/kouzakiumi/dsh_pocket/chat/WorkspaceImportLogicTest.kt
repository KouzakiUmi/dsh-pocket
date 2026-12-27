package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.Workspace
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class WorkspaceImportLogicTest {
    @Test fun activeWorkspaceCanReceiveNewSessionsButCannotBeReplacedDuringPicker() {
        val before = Workspace("w", "/a", "title", emptyList())
        val now = before.copy(sessionIds = listOf("s"), title = "new")
        assertEquals(now, listOf(now).importTarget(before))
        assertNull(listOf(before.copy(path = "/b")).importTarget(before))
        assertNull(listOf(before.copy(workspaceId = "other")).importTarget(before))
        assertNull(listOf(now, before).importTarget(before))
    }

    @Test fun actualStreamLengthIsBoundedEvenWhenTheProviderReportsNoSize() = runBlocking {
        val file = File.createTempFile("workspace", ".zip")
        try {
            val bytes = ByteArray(70_000) { it.toByte() }
            copyWorkspaceArchive(bytes.inputStream(), file, bytes.size.toLong())
            assertArrayEquals(bytes, file.readBytes())
            val failure = runCatching { copyWorkspaceArchive(bytes.inputStream(), file, 69_999) }.exceptionOrNull()
            assertTrue(failure is WorkspaceArchiveTooLarge)
            assertTrue(file.length() <= 69_999)
        } finally { file.delete() }
    }

    @Test fun knownErrorsUseOriginalTranslationsAndNeverRenderHostDetails() {
        val s = L10n.of(L10nLocale.En)
        assertEquals(s.dsImportSignedOut, importFailure(s, "no-chat-account"))
        assertEquals(s.dsImportNotExport, importFailure(s, "unsupported-version"))
        assertEquals(s.dsImportTooLarge, importFailure(s, "too-large"))
        assertEquals(s.dsImportExportFailed, importFailure(s, "download-failed"))
        assertEquals(s.dsImportFailed, importFailure(s, "private host diagnostic"))
    }
}
