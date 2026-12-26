package io.github.kouzakiumi.dsh_pocket.phoneui

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import kotlinx.serialization.json.Json
import org.junit.Assert.*
import org.junit.Test

class PhoneStatusTest {
    @Test fun nativeSnapshotDoesNotConfuseInactiveSelectedTaskWithAnotherBusySession() {
        val native = """{
            "statusRevision":31,"taskProtocol":1,"enabled":true,"task":{"id":0,"active":false},
            "tasks":[{"id":7,"active":true,"backgroundSlot":true,"sessionId":"a"},
            {"id":9,"waitingForApp":{"kind":"unknown"},"pendingCalls":1,"sessionId":"b"},
            {"id":11,"stopped":true,"sessionId":"c","cleanupFailed":true,"finishing":true},
            {"id":12,"stopped":true,"sessionId":"c"},
            {"id":13,"stopped":true,"sessionId":"d","draining":true}],
            "selectedTaskId":9,"parkedBackgroundDisplays":[{"taskId":15,"releasing":true,"cleanupFailed":true}],
            "background":{"preview":{"v":1,"enabled":true}}}"""
        val snapshot = Json.decodeFromString<PhoneStatus>(native)
        assertTrue(snapshot.busy)
        assertEquals(listOf(9L, 7L), snapshot.visibleTasks.map { it.id })
        assertEquals(listOf(7L), snapshot.previewTasks.map { it.id })
        assertEquals(listOf(11L, 13L, 15L), snapshot.recovery.map { it.id })
        assertTrue(snapshot.recovery.first().canClean)
        assertFalse(snapshot.recovery[1].canResume)
        assertFalse(snapshot.recovery.last().canClean)
        assertTrue(snapshot.copy(enabled = false).previewTasks.isEmpty())
    }

    @Test fun policyChangesKeepRuleGroupsExclusiveAndRestorable() {
        val before = Policies(listOf("a.b"), listOf("c.d"), "unknown", false, emptyList(), emptyMap())
        assertEquals(Confirmation.Ask, before.confirmation)
        val change = PolicyEdit.Rule("a.b", AppRule.Confirm)
        val result = before.changedRule(change)
        assertTrue(result.denyPackages.isEmpty())
        assertEquals(listOf("c.d", "a.b"), result.confirmEveryWritePackages)
        val edited = before.copy(denyPackages = emptyList())
        assertTrue("a.b" in edited.packages(listOf("a.b")))
        assertFalse(before.allows(PolicyEdit.Allow("a.b", true), false))
        assertFalse(before.allows(PolicyEdit.Lift(Restriction.System, true), true))
        assertTrue(before.copy(unlocks = mapOf("systemPages" to true)).allows(PolicyEdit.Lift(Restriction.System, false), true))
        assertFalse(before.allows(PolicyEdit.Ocr(true), false))
        assertFalse(before.allows(PolicyEdit.Dismiss(true), false))
        assertTrue(validPackage("app.test_1"))
        listOf("app", "a..b", "a.b ", "a.1b", "a.b\n").forEach { assertFalse(validPackage(it)) }
    }

    @Test fun unsupportedAndInvalidCapabilitiesStayUnavailable() {
        val bad = BackgroundState(privileged = Privilege(2, "root", true, listOf("root")))
        assertTrue(bad.channels.isEmpty())
        assertEquals(PhoneChannel.Off, bad.current)
        assertFalse(bad.ready)
        assertFalse(Parallelism(1, 2, 3, 0).valid)
        assertFalse(Parallelism(1, 2, 0, 1).valid)
        assertTrue(Parallelism(1, 3, 0, 1, "connectionRequired").valid)
        assertFalse(Interruption(count = 1, batchToken = "stale").canAcknowledge)
        assertTrue(Interruption(count = 1, batchToken = "12345678-abcd-1234-abc1-000000000001").canAcknowledge)
        assertFalse(validPairing("12345a", null))
        assertFalse(validPairing("123456", 65536))
        assertTrue(validPairing("012345", null))
        assertTrue(validPairing("012345", 65535))
        assertFalse(PhoneChange.Pair(SetupTarget.Dnd, "012345", null).toString().contains("012345"))
    }

    @Test fun previewAcceptsOnlyBoundedFramesFromTheRequestedTask() {
        fun frame(width: Int, size: Int) = PreviewFrame(7, 1, 2, "frame", width, 300, ByteArray(size))
        assertTrue(frame(800, 128 * 1024).validFor(7))
        assertFalse(frame(800, 1).validFor(6))
        assertFalse(frame(801, 1).validFor(7))
        assertFalse(frame(800, 128 * 1024 + 1).validFor(7))
        assertFalse(PreviewFrame(7, 1, 2, "protected", bytes = byteArrayOf(1)).validFor(7))
    }

    @Test fun selfCheckReportNeverExportsHandlesOrRawDataAndCannotClaimMainSuccess() {
        val result = PhoneCheck(1, true, "done", "target_c2", listOf(
            CheckStep("main", "pass", true),
            CheckStep("ocr", "pass", true),
            CheckStep("device", "pass", false),
            CheckStep("text_zh", "pass", true),
            CheckStep("rogue-stage", "untrusted", true),
        ), "private-run", "secret-reason", "partial")
        assertEquals(listOf("text_zh"), result.verifiedSteps.filter { it.state == "pass" }.map { it.stage })
        L10nLocale.entries.forEach {
            val text = result.report(L10n.of(it))
            assertTrue(text.isNotBlank())
            assertFalse(text.contains("private-run"))
            assertFalse(text.contains("secret-reason"))
            assertFalse(text.contains("rogue-stage"))
        }
    }
}
