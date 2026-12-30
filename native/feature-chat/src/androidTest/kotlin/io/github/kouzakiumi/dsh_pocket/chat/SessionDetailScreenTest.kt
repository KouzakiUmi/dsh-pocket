package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionTraceEvent.Kind
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class SessionDetailScreenTest {
    @get:Rule val rule = createComposeRule()
    private val s = L10n.forTag("zh")
    private val start = System.currentTimeMillis() - 3000
    private val events = listOf(
        SessionTraceEvent(Kind.Start, 1, start, 4),
        SessionTraceEvent(Kind.Step, 3, start + 50, 4, 1),
        SessionTraceEvent(Kind.Reply, 4, start + 500, 4, 1, usage = TokenUsage(12, 5), hasText = true),
    )
    private val end = SessionTraceEvent(Kind.End, 5, start + 2000, 4, reason = "completed")

    @Test fun usageSheetSharesTheContextAndTokenCardsWithoutTheDetailsTurnList() {
        val usage = SessionUsage(projectedTokens = 24, contextWindow = 100, output = 5)
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionUsageContent(usage, sessionTurnsOf(events + end), s, sheetFooter = {
                    androidx.compose.material3.Text("Wallet")
                })
            }
        }
        rule.onNodeWithTag("context-fraction").assertTextContains("24%")
        rule.onNodeWithTag("context-usage").performScrollToNode(hasText("Wallet"))
        rule.onNodeWithText("Wallet").assertExists()
        rule.onNodeWithText(s.hubSessionTurnUsage).assertDoesNotExist()
    }

    @Test fun overviewRoutesEachFigureSeparatelyAndOnlyTheTitleRenames() {
        val clicks = mutableListOf<String>()
        val turns = sessionTurnsOf(events + end)
        rule.setContent {
            DshTheme(darkTheme = false) {
                Column {
                    OverviewFigures(turns, SessionUsage(projectedTokens = 94, contextWindow = 100), 2, s, "Title",
                        rename = { clicks += "rename" }, trajectory = { clicks += "trace" },
                        changes = { clicks += "files" }, context = { clicks += "usage" })
                }
            }
        }
        rule.onNodeWithText(s.activityUsageContextFull).assertExists()
        for (name in listOf("title", "elapsed", "steps", "files", "speed", "context")) {
            rule.onNodeWithTag("overview-$name").performClick()
        }
        rule.runOnIdle { assertEquals(listOf("rename", "trace", "trace", "files", "usage", "usage"), clicks) }
    }

    @Test fun usageShowsNextRequestBreakdownAndHidesWarningWhenOnlyTheLastSampleRemains() {
        var usage by mutableStateOf(SessionUsage(projectedTokens = 92, pressureTokens = 23, contextWindow = 100,
            systemTokens = 20, toolsTokens = 12, messageTokens = 60))
        rule.setContent { DshTheme(darkTheme = false) { SessionUsageContent(usage, emptyList(), s) } }
        rule.onNodeWithText("92%").assertIsDisplayed()
        rule.onNodeWithText(s.activityUsageSystemTokens("20"), substring = true).assertIsDisplayed()
        rule.onNodeWithTag("context-limit").performScrollTo().assertIsDisplayed()
        rule.runOnIdle { usage = usage.copy(projectedTokens = null) }
        rule.onNodeWithText("23%").assertExists()
        rule.onNodeWithTag("context-limit").assertDoesNotExist()
    }

    @Test fun stepShowsOnlyTheFirstTwoMaskedFailureMessagesAndAllRetryAttempts() {
        val turn = sessionTurnsOf(events + end).single()
        val secret = "sk-" + "12345678".repeat(4)
        val span = turn.spans.single().copy(retries = 4,
            retryFailures = listOf("429", "token $secret", "skip this message"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionStepDetail(turn, span, SessionRows(items), s) {}
            }
        }
        rule.onNodeWithTag("session-step-retries").performScrollTo()
            .assertTextEquals("${s.activityStepRetryCount(4)} · 429 · token ${chatMaskedText(secret)}")
        rule.onNodeWithText(secret, substring = true).assertDoesNotExist()
        rule.onNodeWithText("skip this message", substring = true).assertDoesNotExist()
    }

    @Test fun argvAndItsOutputRemainSeparateInStepDetails() {
        val turn = sessionTurnsOf(events + end).single()
        val span = SessionSpan(SpanKind.Tool, 5, 1, start, start + 100, name = "shell", callId = "run", callSeq = 5)
        val raw = """{"command":["bash","-lc","echo a b"]}"""
        val tool = ToolChatItem("run", "shell", raw, ToolStatus.SUCCEEDED, seq = span.seq, callSeq = span.callSeq,
            resultParts = listOf(TextPart("a b")))
        rule.setContent { DshTheme(darkTheme = false) {
            SessionStepDetail(turn, span, SessionRows(listOf(tool)), s) {}
        } }
        val list = rule.onNode(hasScrollToIndexAction())
        list.performScrollToNode(hasText("bash -lc 'echo a b'"))
        rule.onNodeWithContentDescription(s.agentCustomCopyCommand).assertExists()
        list.performScrollToNode(hasText("a b"))
        list.performScrollToNode(hasText(raw))
        rule.onNodeWithText(raw).assertIsDisplayed()
    }

    @Test fun longOutputOpensAndJumpsWithoutShowingColourCodes() {
        val output = "\u001B[31mfirst\n" + "filler\n".repeat(150) + "last\u001B[0m"
        rule.setContent { DshTheme(darkTheme = false) { SessionOutputBlock(s.activityOutput, output, s) } }
        rule.waitUntil(5_000) { rule.onAllNodesWithTag("step-output-full").fetchSemanticsNodes().isNotEmpty() }
        rule.onNodeWithTag("step-output-full").performClick()
        rule.onNodeWithTag("step-output-reader").assertIsDisplayed()
        rule.onNodeWithTag("step-output-jump").performClick()
        rule.onNode(hasText("last") and hasAnyAncestor(hasTestTag("step-output-list"))).assertIsDisplayed()
        rule.onNodeWithTag("step-output-jump").performClick()
        rule.onNode(hasText("first") and hasAnyAncestor(hasTestTag("step-output-list"))).assertIsDisplayed()
        rule.onNodeWithContentDescription(s.commonClose).performClick()
        rule.onNodeWithTag("step-output-reader").assertDoesNotExist()
    }
    private val items = listOf(
        UserChatItem(2, start + 10, "<dsh-note>private</dsh-note>\nRun tests", emptyList(), emptyList()),
        AssistantChatItem("4", "The result", "", seq = 4, turn = 4, step = 1),
    )

    @Test fun summaryRevealsThePromptAndTheRightEdgeOpensStepsWithoutNavigating() {
        var opened: Int? = null
        var loads = 0
        val turns = sessionTurnsOf(events + end)
        rule.setContent {
            DshTheme(darkTheme = false) {
                SessionTrajectory(turns, items, s, hasMore = true, loadingOlder = false,
                    onLoadOlder = { loads++ }, onOpen = { opened = it })
            }
        }
        rule.onNodeWithText("Run tests").assertExists()
        rule.onNodeWithText("private", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("session-span-4").assertDoesNotExist()
        rule.onNodeWithTag("session-steps-1").performClick()
        rule.onNodeWithTag("session-span-4").performClick()
        rule.onNodeWithTag("session-step-detail").assertExists()
        rule.onNodeWithContentDescription(s.commonBack).performClick()
        rule.runOnIdle { assertNull(opened) }
        rule.onNodeWithTag("session-turn-1").performClick()
        rule.onNodeWithTag("session-trajectory").performScrollToIndex(1)
        rule.onNodeWithText(s.hubSessionLoadEarlier).performClick()
        rule.runOnIdle {
            assertEquals(2, opened)
            assertEquals(1, loads)
        }
    }

    @Test fun liveTurnOpensByDefaultAndRetainsItsExpansionAfterCompletion() {
        var completed by mutableStateOf(false)
        val running = sessionTurnsOf(events)
        val finished = sessionTurnsOf(events + end)
        rule.setContent {
            DshTheme(darkTheme = false) {
                val turns = if (completed) finished else running
                Column {
                    SessionStats(turns, s, null, files = 2, agents = 0, jobs = 1)
                    SessionTrajectory(turns, emptyList(), s, hasMore = false, loadingOlder = false,
                        onLoadOlder = {}, onOpen = { error("no prompt") })
                }
            }
        }
        rule.onNodeWithText(s.hubSessionTurnsRunning(1)).assertExists()
        rule.onNodeWithText(s.hubSessionJobs).assertExists()
        rule.onNodeWithText(s.hubTabSubagents).assertDoesNotExist()
        rule.onNodeWithTag("session-span-4").assertExists()
        rule.runOnIdle { completed = true }
        rule.onNodeWithText(s.hubSessionTurns(1)).assertExists()
        rule.onNodeWithTag("session-span-4").assertExists()
        rule.onNodeWithTag("session-turn-1").performClick()
        rule.onNodeWithTag("session-span-4").assertDoesNotExist()
    }

    @Test fun changesKeepEditCountAndOpenTheSharedDiffWithoutReadingFiles() {
        val edit = ToolChatItem("edit", "edit", """{"path":"lib/test.kt","old_string":"old","new_string":"new"}""",
            ToolStatus.SUCCEEDED)
        val files = sessionChanges(listOf(edit, edit), emptyList())
        rule.setContent { DshTheme(darkTheme = false) { SessionChangesList(files, s) } }
        rule.onNodeWithText(s.hubSessionFileCount(1)).assertExists()
        rule.onNodeWithText(s.hubSessionEditCount(2), substring = true).assertExists()
        rule.onNodeWithText("test.kt").performClick()
        rule.onNodeWithTag("chat-file-diff").assertExists()
        rule.onNodeWithText("lib/test.kt").assertExists()
        rule.onNodeWithContentDescription(s.commonClose).performClick()
        rule.onNodeWithTag("chat-file-diff").assertDoesNotExist()
    }

    @Test fun diffStartsAtTappedFileAndSharesWrapBetweenChipsAndSwipes() {
        val files = sessionChanges(listOf("a", "b").map { name ->
            ToolChatItem(name, "edit", """{"path":"lib/$name.kt","old_string":"old","new_string":"$name"}""",
                ToolStatus.SUCCEEDED)
        }, emptyList())
        rule.setContent { DshTheme(darkTheme = false) { SessionChangesList(files, s) } }
        rule.onNodeWithTag("session-change-lib/b.kt").performClick()
        rule.onNodeWithText("lib/b.kt").assertExists()
        rule.onNodeWithTag("diff-pages").performTouchInput { swipeRight() }
        rule.onNodeWithText("lib/a.kt").assertExists()
        rule.onNodeWithTag("diff-wrap").performClick()
        rule.onNodeWithTag("diff-pages").performTouchInput { swipeLeft() }
        rule.onNodeWithText("lib/a.kt").assertExists()
        rule.onNodeWithTag("diff-file-1").performClick()
        rule.onNodeWithText("lib/b.kt").assertExists()
        rule.onNodeWithTag("diff-wrap").performClick()
        rule.onNodeWithContentDescription(s.commonClose).performClick()
        rule.onNodeWithTag("chat-file-diff").assertDoesNotExist()
    }
}
