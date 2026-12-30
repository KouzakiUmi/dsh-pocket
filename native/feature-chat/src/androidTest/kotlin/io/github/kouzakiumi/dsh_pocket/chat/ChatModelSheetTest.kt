package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.viewModelSelect
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelCatalog
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.ModelProviderFailure
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderGroup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderEntry
import io.github.kouzakiumi.dsh_pocket.core.protocol.ProviderSetup
import io.github.kouzakiumi.dsh_pocket.core.protocol.ReasoningEffort
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxLink
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshMuxOptions
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionDirectory
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlin.time.Duration
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ChatModelSheetTest {

    @get:Rule
    val rule = createComposeRule()

    private val en = L10n.of(L10nLocale.En)

    @Test fun modelExtensionsOnlyAppearInTheirSessionAndNeverWriteAModelOnNavigation() {
        var session by mutableStateOf<String?>(null)
        val options = object : ChatModelOptions {
            @Composable override fun Rows(sessionId: String, enabled: Boolean, open: (String) -> Unit) {
                TextButton(onClick = { open("tools") }, enabled = enabled) { Text("Open $sessionId") }
            }
            @Composable override fun Page(sessionId: String, key: String, close: () -> Unit) {
                TextButton(onClick = close) { Text("Back $key $sessionId") }
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatModelOptions provides options) {
                    ChatModelSheetContent(
                        state = ChatModelSheetState(phase = ChatModelPhase.Ready(catalog, null)), strings = en,
                        onQueryChange = {}, onRetryLoad = {}, onSelect = { error("unexpected write") },
                        onRetrySelect = {}, onDismissActionError = {}, sessionId = session,
                    )
                }
            }
        }
        rule.onNodeWithText("Open null").assertDoesNotExist()
        rule.onNodeWithText("Open ").assertDoesNotExist()
        rule.runOnIdle { session = "chat-1" }
        rule.onNodeWithText("Open chat-1").performClick()
        rule.onNodeWithText("Back tools chat-1").performClick()
        rule.onNodeWithText("Open chat-1").performClick()
        rule.runOnIdle { session = "chat-2" }
        rule.onNodeWithText("Back tools chat-1").assertDoesNotExist()
        rule.onNodeWithText("Open chat-2").assertExists()
    }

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

    @Test fun provisionalHighlightDoesNotPreventAnExplicitSelectionAndProjectionRetryDoesNotWrite() {
        var status by mutableStateOf(ChatModelPhase.Projection.Pending)
        val writes = mutableListOf<ModelSelection>()
        var retries = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatModelSheetContent(
                    state = ChatModelSheetState(phase = ChatModelPhase.Ready(catalog.copy(failures = emptyList()), null, status)),
                    strings = en, onQueryChange = {}, onRetryLoad = { error("catalog already loaded") },
                    onRetryProjection = { retries++ }, onSelect = { writes += it }, onRetrySelect = {},
                    onDismissActionError = {}, onReselect = { error("not yet confirmed") },
                )
            }
        }
        val card = rule.onNodeWithTag(ChatModelSheetTags.modelRow("deepseek-official", "deepseek-flash"))
        card.assertIsSelected()
        rule.runOnIdle { assertEquals(0, writes.size) }
        card.performClick()
        rule.runOnIdle { status = ChatModelPhase.Projection.Failed }
        card.assertIsNotSelected()
        rule.onNodeWithTag(ChatModelSheetTags.Refresh).performClick()
        rule.runOnIdle {
            assertEquals(1, retries)
            assertEquals(listOf(catalog.defaultSelection), writes)
        }
    }

    @Test fun refreshIsAvailableForEmptyOrPartialCatalogsAndNeverEchoesServerDetails() {
        var shown by mutableStateOf(catalog.copy(groups = emptyList(), failures = emptyList()))
        var loading by mutableStateOf(false)
        var requests = 0
        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatModelSheetContent(
                    state = ChatModelSheetState(phase = ChatModelPhase.Ready(shown, null)),
                    strings = en, onQueryChange = {}, onRetryLoad = { requests++; loading = true },
                    onSelect = { error("unexpected write") }, onRetrySelect = {}, onDismissActionError = {},
                    readOnly = loading, refreshing = loading,
                )
            }
        }
        val refresh = rule.onNodeWithTag(ChatModelSheetTags.Refresh)
        val card = rule.onNodeWithTag(ChatModelSheetTags.modelRow("deepseek-official", "deepseek-flash"))
        refresh.assertIsDisplayed().performClick()
        refresh.assertIsNotEnabled()
        rule.runOnIdle { shown = catalog.copy(groups = emptyList()); loading = false }
        rule.onNodeWithText("Pi AI", substring = true).assertIsDisplayed()
        rule.onNodeWithText("Missing key", substring = true).assertDoesNotExist()
        refresh.performClick()
        rule.runOnIdle { shown = catalog; loading = false }
        card.assertIsDisplayed().assertIsEnabled()
        rule.onNodeWithText("Missing key", substring = true).assertDoesNotExist()
        refresh.performClick()
        card.assertIsNotEnabled()
        refresh.assertIsNotEnabled()
        rule.runOnIdle { shown = catalog.copy(failures = emptyList()); loading = false }
        refresh.assertDoesNotExist()
        card.assertIsEnabled()
        rule.runOnIdle { assertEquals(3, requests) }
    }

    @Test fun emptyCatalogOpensManagementDuringReadAndRecoversWithoutRestartingTheSheet() {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var reads = 0
        val actions = mutableListOf<ProviderEntry>()
        var closes = 0
        val setup = ChatModelSetup({
            if (++reads == 1) {
                gate.await()
                error("private-endpoint")
            }
            ProviderSetup(enterKey = true, add = false)
        }) { actions.add(it) }
        val empty = catalog.copy(groups = emptyList(), failures = emptyList())
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatModelSetup provides setup) {
                    ChatModelSheetContent(ChatModelSheetState(phase = ChatModelPhase.Ready(empty, null)),
                        en, {}, {}, { error("no selection") }, {}, {}, onOpenSettings = { closes++ })
                }
            }
        }
        rule.onNodeWithTag(ChatModelSheetTags.Manage).assertIsEnabled().performClick()
        rule.onNodeWithTag("chat-model-key").assertDoesNotExist()
        rule.runOnIdle { gate.complete(Unit) }
        rule.onNodeWithText("private-endpoint", substring = true).assertDoesNotExist()
        rule.onNodeWithTag("chat-model-setup-retry").performClick()
        rule.onNodeWithTag("chat-model-key").performClick()
        rule.onNodeWithTag("chat-model-setup-retry").assertDoesNotExist()
        rule.runOnIdle {
            assertEquals(2, reads)
            assertEquals(listOf(ProviderEntry.List, ProviderEntry.EnterKey), actions)
            assertEquals(2, closes)
        }
    }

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
        rule.onNodeWithTag(ChatModelSheetTags.ProviderFailure).assertIsDisplayed()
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

        state = ChatModelSheetState(phase = ChatModelPhase.Error(ModelRequestFailure.Unavailable))
        rule.waitForIdle()
        rule.onNodeWithTag(ChatModelSheetTags.LoadError).assertIsDisplayed()
        rule.onNodeWithText("Service unavailable. Try again later.").assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.Retry).performClick()
        assertEquals(1, retried)
    }

    @Test
    fun searchFilterSelectionEffortAndActionRetryWorkEndToEnd() {
        val selected = mutableListOf<ModelSelection>()
        var reselected = 0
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
                    onReselect = { reselected++ },
                    onRetrySelect = { retrySelectCalls += 1 },
                    onDismissActionError = { state = state.copy(actionError = null, pendingRetry = null) },
                )
            }
        }

        val flash = rule.onNodeWithTag(ChatModelSheetTags.modelRow("deepseek-official", "deepseek-flash"))
        val mini = rule.onNodeWithTag(ChatModelSheetTags.modelRow("openai-compat", "gpt-5-mini"))
        flash.assertIsDisplayed().assertIsSelected().performClick()
        mini.assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.ProviderFailure).assertDoesNotExist()
        assertEquals(1, reselected)
        assertEquals(emptyList<ModelSelection>(), selected)

        // Search only the browsed channel. Neither filtering nor a stale card can switch models.
        val oldAction = checkNotNull(flash.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.onNodeWithTag(ChatModelSheetTags.Search).performTextInput("mini")
        flash.assertDoesNotExist()
        mini.assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.Empty).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.Channel).performClick()
        rule.onNodeWithTag(ChatModelSheetTags.channelItem("openai-compat")).performClick()
        mini.assertIsDisplayed()
        rule.runOnIdle { oldAction() }
        assertEquals(1, reselected)
        assertEquals(emptyList<ModelSelection>(), selected)

        // An effort gesture still edits the active model, even if its card is hidden.
        rule.onNodeWithTag(
            ChatModelSheetTags.effortChip("deepseek-official", "deepseek-flash", "high"),
        ).performClick()
        assertEquals(
            listOf(ModelSelection("deepseek-official", "deepseek-flash", "high")),
            selected,
        )

        rule.onNodeWithTag(ChatModelSheetTags.SearchClear).performClick()
        flash.assertDoesNotExist()
        mini.performClick()
        assertEquals(ModelSelection("openai-compat", "gpt-5-mini"), selected.last())

        // Selecting state disables effort chips to prevent double submits.
        state = state.copy(
            selecting = ModelSelection("deepseek-official", "deepseek-flash", "high"),
        )
        rule.waitForIdle()
        rule.onNodeWithTag(
            ChatModelSheetTags.effortChip("deepseek-official", "deepseek-flash", "low"),
        ).assertIsNotEnabled()
        rule.onNodeWithTag(ChatModelSheetTags.effortChip("deepseek-official", "deepseek-flash", "high"))
            .assertIsSelected()
        mini.assertIsNotEnabled()

        // Default-save failure warning and action error retry banner render explicitly.
        state = state.copy(
            selecting = null,
            defaultSaveFailed = true,
            actionError = "Switch failed",
            pendingRetry = ChatModelStep.Write(ModelSelection("openai-compat", "gpt-5-mini")),
        )
        rule.waitForIdle()
        rule.onNodeWithTag(ChatModelSheetTags.DefaultSaveWarning).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.ActionError).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.ActionRetry).performClick()
        assertEquals(1, retrySelectCalls)
    }

    @Test fun acknowledgedWriteShowsNormalizedReceiptAndRefreshAllowsExplicitReselection() {
        val applied = checkNotNull(catalog.defaultSelection)
        val writes = mutableListOf<ModelSelection>()
        var reads = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatModelSheetContent(
                    state = ChatModelSheetState(
                        phase = ChatModelPhase.Ready(catalog.copy(failures = emptyList()), null, ChatModelPhase.Projection.Failed),
                        actionError = "", pendingRetry = ChatModelStep.Confirm(applied, acknowledged = true),
                    ),
                    strings = en, onQueryChange = {}, onRetryLoad = { error("catalog already loaded") },
                    onSelect = { writes += it }, onRetrySelect = { reads++ }, onDismissActionError = {},
                    onReselect = { error("the previous model has not been confirmed") },
                )
            }
        }
        rule.onNodeWithText("The host accepted your choice.", substring = true).assertExists()
        rule.onNodeWithText("DeepSeek · Flash", substring = true).assertExists()
        rule.onNodeWithTag(ChatModelSheetTags.Refresh).assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.ActionRetry).assertTextEquals("Refresh").performClick()
        assertEquals(1, reads)
        assertEquals(emptyList<ModelSelection>(), writes)
        rule.onNodeWithTag(ChatModelSheetTags.modelRow(applied.provider, applied.model)).assertIsNotSelected().performClick()
        assertEquals(listOf(applied), writes)
    }

    @Test fun unconfirmedSwitchIdentifiesTheSpecificTwinInTheReceipt() {
        val twins = ProviderGroup("fixture", "Test One", listOf(
            ModelInfo("fixture", "t1", "Twins"), ModelInfo("fixture", "t2", "Twins"),
        ))
        val shown = catalog.copy(defaultSelection = null, groups = listOf(twins), failures = emptyList())
        var id by mutableStateOf("t1")
        rule.setContent {
            DshTheme(darkTheme = false) {
                val pending = ChatModelStep.Confirm(ModelSelection("fixture", id), acknowledged = true)
                ChatModelSheetContent(ChatModelSheetState(
                    ChatModelPhase.Ready(shown, null, ChatModelPhase.Projection.Failed),
                    actionError = "", pendingRetry = pending,
                ), en, {}, {}, {}, {}, {})
            }
        }
        rule.onNodeWithText("Test One · Twins (t1)", substring = true).assertExists()
        rule.runOnIdle { id = "t2" }
        rule.onNodeWithText("Test One · Twins (t2)", substring = true).assertExists()
        rule.onNodeWithText("Test One · Twins (t1)", substring = true).assertDoesNotExist()
    }

    @Test fun refreshingCatalogRemainsVisibleButRefusesSelectionAndRetry() {
        val current = checkNotNull(catalog.defaultSelection)
        var readOnly by mutableStateOf(false)
        var writes = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatModelSheetContent(ChatModelSheetState(phase = ChatModelPhase.Ready(catalog, current),
                    actionError = "Switch failed", pendingRetry = ChatModelStep.Write(current)), en, {}, {}, { writes++ }, { writes++ }, {},
                    readOnly = readOnly)
            }
        }
        val chip = rule.onNodeWithTag(ChatModelSheetTags.effortChip(current.provider, current.model, "high"))
        val action = checkNotNull(chip.fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        readOnly = true
        chip.assertIsNotEnabled()
        rule.onNodeWithTag(ChatModelSheetTags.ActionRetry).assertIsNotEnabled()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow(current.provider, current.model)).assertIsNotEnabled()
        rule.runOnIdle { action() }
        assertEquals(0, writes)
        readOnly = false
        chip.assertIsEnabled()
    }

    private fun directory() = SessionDirectory.from(object : DshCarrier {
        override val kind = "fixture"
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("No stream")
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            assertEquals("models/catalog", endpoint)
            return DshRpcResult.Ok(Json.parseToJsonElement("""{
                "groups":[{"id":"p","models":[{"id":"chat","reasoning":{"efforts":[{"id":"low"},{"id":"high"}]}},
                                               {"id":"other"}]}]
            }"""))
        }
    })

    @Test fun newChatReselectClosesWithoutWritingAndSingleChannelIsImplicit() {
        val directory = directory()
        var closed = 0
        rule.setContent {
            DshTheme(darkTheme = false) {
                NewChatModelSheet(directory, ModelSelection("p", "chat", "low"), en, { closed++ }, autoDismiss = true) {
                    error("Reselection must not save")
                }
            }
        }
        rule.onNodeWithTag(ChatModelSheetTags.Channel).assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("p", "chat")).performClick()
        rule.runOnIdle { assertEquals(1, closed) }
    }

    @Test fun shortPickerNamesProviderShowsCheckAndOpensManagementWithoutProbingTheAccount() {
        val directory = directory()
        val events = mutableListOf<String>()
        val setup = ChatModelSetup({ error("No setup probe on a nonempty directory") }) {
            assertEquals(ProviderEntry.List, it)
            events.add("providers")
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatModelSetup provides setup) {
                    NewChatModelSheet(directory, ModelSelection("p", "chat", "low"), en,
                        { events.add("close") }, autoDismiss = true) { error("navigation cannot select") }
                }
            }
        }
        rule.onNodeWithText(en.viewModelSelect).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.Provider).assertTextEquals("p")
        rule.onNodeWithTag(ChatModelSheetTags.Search).assertDoesNotExist()
        val current = ChatModelSheetTags.modelRow("p", "chat")
        rule.onNodeWithTag(current).assertIsSelected()
        rule.onNodeWithTag("$current:checked", useUnmergedTree = true).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.Manage).performScrollTo().performClick()
        rule.runOnIdle { assertEquals(listOf("providers", "close"), events) }
    }

    @Test fun missingSessionRouteShowsExactIdAndExplicitClearLeavesTheCatalogDefaultUnchecked() {
        val available = catalog.copy(failures = emptyList())
        val missing = ModelSelection("openai-compat", "retired-free")
        var state by mutableStateOf(ChatModelPhase.Ready(available, missing))
        var refreshed = 0
        val choices = mutableListOf<ModelSelection>()
        rule.setContent {
            DshTheme(darkTheme = true) {
                ChatModelSheetContent(ChatModelSheetState(phase = state), en, {}, { refreshed++ },
                    { choices += it }, {}, {}, sessionId = "active")
            }
        }
        rule.onNodeWithText("openai-compat / retired-free", substring = true).assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("openai-compat", "gpt-5-mini")).assertIsNotSelected()
        rule.onNodeWithTag(ChatModelSheetTags.Refresh).performClick()
        rule.runOnIdle {
            assertEquals(1, refreshed)
            assertEquals(emptyList<ModelSelection>(), choices)
            state = ChatModelPhase.Ready(available, null, explicitlyCleared = true)
        }
        rule.onNodeWithText("retired-free", substring = true).assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.modelRow("deepseek-official", "deepseek-flash"))
            .assertIsNotSelected().performClick()
        rule.runOnIdle { assertEquals(listOf(available.defaultSelection), choices) }
    }

    @Test fun aCatalogRefreshPreservesScrollButSearchingStartsAtTheFirstMatch() {
        val rows = (1..80).map { ModelInfo("p", "model-$it", "Entry $it") }
        val group = ProviderGroup("p", "My provider", rows)
        val choice = ModelSelection("p", "model-72")
        var data by mutableStateOf(ModelCatalog(choice, listOf("p"), listOf(group), emptyList()))
        var query by mutableStateOf("")
        rule.setContent {
            DshTheme(darkTheme = false) {
                ChatModelSheetContent(ChatModelSheetState(ChatModelPhase.Ready(data, choice), query), en,
                    { query = it }, {}, { error("no write") }, {}, {})
            }
        }
        fun entry(id: Int) = rule.onNodeWithTag(ChatModelSheetTags.modelRow("p", "model-$id"))
        entry(72).assertIsSelected().assertIsDisplayed()
        rule.onNodeWithTag(ChatModelSheetTags.List).performScrollToIndex(12)
        entry(72).assertDoesNotExist()
        rule.runOnIdle { data = data.copy(groups = listOf(group.copy(name = "Updated provider"))) }
        entry(72).assertDoesNotExist()
        rule.onNodeWithTag(ChatModelSheetTags.Search).performTextInput("Entry 1")
        entry(1).assertIsDisplayed()
    }

    @Test fun reducedMotionAppliesEffortBeforeDismissing() {
        val directory = directory()
        val events = mutableListOf<String>()
        rule.setContent {
            DshTheme(darkTheme = false) {
                CompositionLocalProvider(LocalChatPreferences provides ChatPreferences(animations = false)) {
                    NewChatModelSheet(directory, ModelSelection("p", "chat", "low"), en,
                        { events.add("close") }, autoDismiss = true) { events.add(checkNotNull(it.reasoningEffort)) }
                }
            }
        }
        rule.onNodeWithTag(ChatModelSheetTags.effortChip("p", "chat", "high")).performClick()
        rule.runOnIdle { assertEquals(listOf("high", "close"), events) }
    }
}
