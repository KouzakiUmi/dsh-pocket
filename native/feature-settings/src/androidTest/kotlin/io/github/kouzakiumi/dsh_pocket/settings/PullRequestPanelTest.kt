package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeChatProgress
import io.github.kouzakiumi.dsh_pocket.nativeclient.NativeProgressTodo
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PullRequestPanelTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")

    @Test fun onlyTheFirstThreeOutstandingTodosAreListedAndTheFooterOpensProgress() {
        var opened = 0
        val progress = mutableStateOf(NativeChatProgress())
        compose.setContent {
            DshTheme(darkTheme = false) {
                SessionProgressOverview(progress.value, false, strings) { opened++ }
            }
        }
        compose.onNodeWithTag("overview-progress").assertDoesNotExist()
        compose.runOnIdle {
            progress.value = NativeChatProgress(todos = listOf(NativeProgressTodo("finished", "completed")) +
                (1..4).map { NativeProgressTodo("task-$it", "pending") })
        }
        compose.onNodeWithText("1/5").assertExists()
        compose.onNodeWithText("finished").assertDoesNotExist()
        compose.onNodeWithText("task-3").assertExists()
        compose.onNodeWithText("task-4").assertDoesNotExist()
        compose.onNodeWithText(strings.shellPanelTodosLeft(1)).performClick()
        compose.runOnIdle { assertEquals(1, opened) }
    }

    @Test fun failuresStayVisibleOtherChecksExpandAndRefreshDoesNotAuthorize() {
        val secrets = object : SecretStore {
            override suspend fun read(key: String): String? = error("no account read in a view")
            override suspend fun write(key: String, value: String): Unit = error("unexpected write")
            override suspend fun delete(key: String): Unit = error("unexpected delete")
            override suspend fun readAll(): Map<String, String> = error("unexpected readAll")
            override suspend fun deleteAll(): Unit = error("unexpected deleteAll")
            override suspend fun contains(key: String): Boolean = error("unexpected access")
        }
        val account = PullAccount(secrets, PullTransport { error("unexpected network access") })
        val repo = checkNotNull(PullRepo.fromPath("octo/app"))
        val git = WorkspaceGit("branch", repo, listOf(repo), null, null)
        val pull = PullStatus(repo, 19, "Review", "https://github.com/octo/app/pull/19", PullState.Draft,
            "branch", "main", checks = listOf(PullCheck("android-build", PullOutcome.Failed, null),
                PullCheck("unit-tests", PullOutcome.Passed, null)), truncated = true)
        val lookup = mutableStateOf(PullLookup(git))
        val refreshes = AtomicInteger()
        compose.setContent {
            DshTheme(darkTheme = false) {
                PullOverview(lookup.value, account, strings, true, { refreshes.incrementAndGet() }, { true })
            }
        }
        compose.onNodeWithTag("overview-pull-request").assertDoesNotExist()
        compose.runOnIdle { lookup.value = PullLookup(git, pull) }
        compose.onNodeWithTag("overview-pull-request").performClick()
        compose.onNodeWithText("android-build").assertExists()
        compose.onNodeWithText("unit-tests").assertDoesNotExist()
        compose.onNodeWithText(strings.pullRequestChecksTruncated).assertDoesNotExist()
        compose.onNodeWithTag("pull-request-checks-more").performScrollTo().performClick()
        compose.onNodeWithText("unit-tests").assertExists()
        compose.onNodeWithText(strings.pullRequestChecksTruncated).assertExists()
        compose.onNodeWithContentDescription(strings.pullRequestRefresh).performClick()
        compose.runOnIdle {
            assertEquals(1, refreshes.get())
            lookup.value = PullLookup(git, failure = PullFailure.NotFound)
        }
        compose.onNodeWithText("android-build").assertDoesNotExist()
        compose.onNodeWithText(strings.pullRequestSignInNeeded("octo/app")).assertExists()
        compose.onNodeWithTag("pull-request-account").assertHasClickAction()
    }

    @Test fun hostRosterChangeRetiresExistingPickerAndReadOnlySessionCannotCommit() {
        val requests = mutableListOf<String>()
        val carrier = object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no subscription")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                requests += endpoint
                val reply = when (endpoint) {
                    "execHostOption/state" ->
                        """{"hosts":[{"handle":"builder","displayName":"Builder"}],"selection":null}"""
                    "execHostOption/listDirectories" ->
                        """{"path":"/home","home":"/home","root":"/","crumbs":[],
                            "directories":[{"name":".config","path":"/home/.config"}],"truncated":false}"""
                    else -> error("unexpected mutation")
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(reply))
            }
        }
        val readOnly = mutableStateOf(false)
        val generation = mutableLongStateOf(0L)
        compose.setContent {
            DshTheme(darkTheme = false) {
                ExecHostRow(carrier, "main", strings, true, generation.longValue, { true }, readOnly.value,
                    under = false, onAddSsh = null)
            }
        }
        compose.onNodeWithTag("overview-exec-host").performClick()
        compose.onNodeWithTag("exec-host-builder").performScrollTo().performClick()
        compose.onNodeWithText(".config").assertDoesNotExist()
        compose.onNodeWithTag("exec-host-show-hidden").performScrollTo().performClick()
        compose.onNodeWithText(".config").assertExists()
        compose.runOnIdle { generation.longValue++ }
        compose.onNodeWithText(".config").assertDoesNotExist()
        compose.runOnIdle { readOnly.value = true }
        compose.onNodeWithTag("overview-exec-host").assertHasNoClickAction()
        compose.runOnIdle {
            assertEquals(1, requests.count { it == "execHostOption/listDirectories" })
            assertTrue(requests.all { it == "execHostOption/state" || it == "execHostOption/listDirectories" })
        }
    }
}
