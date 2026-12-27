package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelProviderFailure
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderEntry
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderSetup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatModelSheetTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    private val catalog = ModelCatalog(
        defaultSelection = ModelSelection("deepseek-official", "deepseek-flash", "medium"),
        routableProviders = listOf("deepseek-official", "openai-compat"),
        groups = listOf(
            ProviderGroup(
                id = "deepseek-official",
                name = "DeepSeek",
                models = listOf(
                    ModelInfo(
                        provider = "deepseek-official",
                        id = "deepseek-flash",
                        name = "DeepSeek Flash",
                        description = "Fast model",
                        efforts = listOf(
                            ReasoningEffort("low", "Low"),
                            ReasoningEffort("medium", "Medium"),
                            ReasoningEffort("high", "High"),
                        ),
                        defaultEffort = "medium",
                    ),
                ),
            ),
            ProviderGroup(
                id = "openai-compat",
                name = "OpenAI",
                models = listOf(
                    ModelInfo(
                        provider = "openai-compat",
                        id = "gpt-5-mini",
                        name = "GPT-5 Mini",
                    ),
                ),
            ),
        ),
        failures = listOf(
            ModelProviderFailure("pi-ai", "Pi AI", "Missing key"),
        ),
    )

    @Test fun emptyCatalogUsesSetupOnlyForAnExplicitlyMissingKeyAndNeverForAFailedProvider() {
        val opened = mutableListOf<ProviderEntry>()
        var reads = 0
        val setup = ChatModelSetup({ reads++; ProviderSetup(true, true) }) { opened += it }
        var empty by mutableStateOf(catalog.copy(groups = emptyList(), failures = emptyList()))
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatModelSetup provides setup) {
                    ChatModelSheetContent(ChatModelSheetState(phase = ChatModelPhase.Ready(empty, null)),
                        en, {}, {}, { error("no selection") }, {}, {})
                }
            }
        }
        rule.onNodeWithTag("chat-model-key").performClick()
        rule.onNodeWithTag("chat-model-add").performClick()
        empty = empty.copy(failures = catalog.failures)
        rule.onNodeWithTag("chat-model-key").assertDoesNotExist()
        rule.onNodeWithTag("chat-model-manage").performClick()
        rule.runOnIdle {
            assertEquals(1, reads)
            assertEquals(listOf(ProviderEntry.EnterKey, ProviderEntry.Add, ProviderEntry.List), opened)
        }
    }

    @Test
    fun loadingAndLoadErrorStatesExposeRetryAction() {
        var retried = 0
        var state by mutableStateOf(ChatModelSheetState(phase = ChatModelPhase.Loading))

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatModelSheetContent(
                    state = state,
                    strings = en,
                    onQueryChange = {},
                    onRetryLoad = { retried += 1 },
                    onSelect = {},
                    onRetrySelect = {},
                    onDismissActionError = {},
                )
            }
        }

        rule.onNodeWithTag(ChatModelSheetTags.Loading).assertIsDisplayed()

        state = ChatModelSheetState(phase = ChatModelPhase.Error("Host unreachable"))
        rule.waitForIdle()
        rule.onNodeWithTag(ChatModelSheetTags.LoadError).assertIsDisplayed()
        rule.onNodeWithText("Host unreachable").assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.Retry).performClick()
        assertEquals(1, retried)
    }

    @Test
    fun searchFilterSelectionEffortAndActionRetryWorkEndToEnd() {
        val selected = mutableListOf<ModelSelection>()
        var retrySelectCalls = 0
        val current = ModelSelection("deepseek-official", "deepseek-flash", "medium")
        var state by mutableStateOf(
            ChatModelSheetState(
                phase = ChatModelPhase.Ready(catalog, current),
            ),
        )

        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatModelSheetContent(
                    state = state,
                    strings = en,
                    onQueryChange = { q -> state = state.copy(query = q) },
                    onRetryLoad = {},
                    onSelect = { selected.add(it) },
                    onRetrySelect = { retrySelectCalls += 1 },
                    onDismissActionError = { state = state.copy(actionError = null, pendingRetry = null) },
                )
            }
        }

        rule.onNodeWithTag(ChatModelSheetTags.modelRow("deepseek-official", "deepseek-flash")).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("openai-compat", "gpt-5-mini")).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.ProviderFailure).assertIsDisplayed()

        // Tap effort chip -> emits exact selection with effort.
        rule.onNodeWithTag(
            ChatModelSheetTags.effortChip("deepseek-official", "deepseek-flash", "high"),
        ).performClick()
        assertEquals(
            listOf(ModelSelection("deepseek-official", "deepseek-flash", "high")),
            selected,
        )

        // Filter search narrows results, clearing restores them.
        rule.onNodeWithTag(ChatModelSheetTags.Search).performTextInput("mini")
        rule.waitForIdle()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("openai-compat", "gpt-5-mini")).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("deepseek-official", "deepseek-flash")).assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.SearchClear).performClick()
        rule.waitForIdle()

        // Selecting state disables effort chips to prevent double submits.
        state = state.copy(
            selecting = ModelSelection("deepseek-official", "deepseek-flash", "high"),
        )
        rule.waitForIdle()
        rule.onNodeWithTag(
            ChatModelSheetTags.effortChip("deepseek-official", "deepseek-flash", "low"),
        ).assertIsNotEnabled()

        // Default-save failure warning and action error retry banner render explicitly.
        state = state.copy(
            selecting = null,
            defaultSaveFailed = true,
            actionError = "Switch failed",
            pendingRetry = ModelSelection("openai-compat", "gpt-5-mini"),
        )
        rule.waitForIdle()
        rule.onNodeWithTag(ChatModelSheetTags.DefaultSaveWarning).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.ActionError).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.ActionRetry).performClick()
        assertEquals(1, retrySelectCalls)
    }
}
