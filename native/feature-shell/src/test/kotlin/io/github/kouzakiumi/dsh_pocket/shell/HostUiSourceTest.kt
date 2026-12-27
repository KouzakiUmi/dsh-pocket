package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.chat.parseHostUiConfig
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import java.io.File
import java.nio.file.Files
import java.time.Instant
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class HostUiSourceTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun skillTakesPrecedenceAndOnlyAnAbsoluteGuestPathCanBeRead() {
        assertEquals("/opt/dsh/dsh-go/ui.json", remoteUiPath("/opt/dsh/skills/dsh-go-ui/SKILL.md", "/root"))
        assertEquals("/root/.dsh/dsh-go/ui.json", remoteUiPath("/wrong/skill", "/root/"))
        assertNull(remoteUiPath("../tmp/skills/dsh-go-ui", null))
        assertNull(remoteUiPath(null, "/home/../data"))
        assertNull(remoteUiPath(null, "relative"))
        assertNull(remoteUiPath(null, null))
    }

    @Test fun chooseRecentNonemptyPrimarySessionWithoutStartingOne() {
        fun row(id: String, time: Long, blank: Boolean = false, origin: String? = null) =
            SessionSummary(id, Instant.ofEpochSecond(time), false, blank, true, origin = origin)
        assertNull(uiSession(emptyList()))
        assertEquals("recent", uiSession(listOf(row("old", 1), row("recent", 2),
            row("draft", 3, true), row("worker", 4, origin = "subagent"))))
    }

    @Test fun missingBadAndOversizeAreDistinctAndStatusContainsNoDraftText() {
        val source = LocalUiSource(temp.root)
        assertEquals(UiRead.Unavailable, source.read())
        val folder = File(temp.root, "runtime/rootfs/root/.dsh/dsh-go")
        assertTrue(folder.parentFile!!.mkdirs())
        assertEquals(UiRead.Missing, source.read())
        val file = File(folder, "ui.json")
        file.writeBytes(byteArrayOf(0xc3.toByte()))
        assertEquals(UiRead.Invalid, source.read())
        file.writeBytes(ByteArray(65537))
        assertEquals(UiRead.TooLarge, source.read())
        val raw = """{"version":1,"composer":{"quickActions":[{"label":"private","action":{"type":"send","text":"never-submit"}}]}}"""
        file.writeText(raw)
        assertEquals(UiRead.Text(raw), source.read())
        val config = parseHostUiConfig(raw, "local:local", strings = L10n.forTag("zh"))
        assertEquals(1, config.appliedCount)
        source.status(config, false)
        val status = File(folder, "ui.status.json").readText()
        assertFalse(status.contains("never-submit"))
        assertEquals(1, JSONObject(status).getInt("applied"))
        assertEquals(raw, file.readText())
    }

    @Test fun localLinkCannotRedirectPreferencesOutsideGuest() {
        val source = LocalUiSource(temp.root)
        val folder = File(temp.root, "runtime/rootfs/root/.dsh/dsh-go")
        assertTrue(folder.mkdirs())
        val other = temp.newFile("other")
        other.writeText("private")
        try { Files.createSymbolicLink(File(folder, "ui.json").toPath(), other.toPath()) }
        catch (_: java.nio.file.FileSystemException) { return } // Windows without symlink rights
        assertEquals(UiRead.Unavailable, source.read())
    }
}
