package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*

/** Inline row anchors reachable via LocalSettingFocus / settingFocus on their destination page. */
internal fun settingsSearchFocusRow(hit: NativeSettingsHit, page: ShellPage, destination: ShellPage): String? {
    val row = when {
        hit.id.startsWith("switch-") -> hit.id.removePrefix("switch-")
        else -> hit.id.substringAfter('/', "")
    }
    return row.takeIf {
        it.isNotEmpty() && destination == page &&
            (page in devicePages || page == ShellPage.Remote || page == ShellPage.Engine)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SettingsSearch(
    strings: L10n, model: ShellModel, recent: List<String>, availability: SettingsAvailability,
    navigate: (ShellPage) -> Unit, openSetting: (ShellPage, String) -> Unit, back: () -> Unit,
) {
    var query by rememberSaveable(stateSaver = TextFieldValue.Saver) { mutableStateOf(TextFieldValue()) }
    val index = remember(strings, availability) { settingsSearchIndex(strings, availability) }
    val hits = remember(index, query.text) { index.search(query.text) }
    val keyboard = LocalSoftwareKeyboardController.current
    val focus = remember { FocusRequester() }
    var focused by remember { mutableStateOf(false) }
    var first by rememberSaveable { mutableStateOf(true) }
    val list = rememberLazyListState()
    fun fill(text: String) {
        query = TextFieldValue(text, selection = TextRange(text.length))
        focus.requestFocus()
        keyboard?.show()
    }
    fun open(hit: NativeSettingsHit) {
        val value = query.text
        if (!hit.enabled || value.isBlank() || hit !in index.search(value)) return
        keyboard?.hide()
        model.change { rememberSearch(value) }
        val page = hit.targetPage()
        val destination = availability.destination(page)
        val row = settingsSearchFocusRow(hit, page, destination)
        if (row != null) openSetting(page, row) else navigate(destination)
    }

    DshSettingsScaffold(
        title = strings.searchSettingsHint,
        modifier = Modifier.testTag("page-Search"),
        onNavigateBack = back,
        backContentDescription = strings.commonBack,
        listState = list,
        contentPadding = PaddingValues(bottom = 24.dp),
    ) {
        val shape = RoundedCornerShape(24.dp)
        // Like Flutter AppPage.hero, the search capsule lives inside the scroll view and
        // scrolls away, instead of squeezing the list into the space left above the IME.
            item(key = "query-field") {
                val colors = MaterialTheme.colorScheme
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                        .heightIn(min = 48.dp).background(colors.surfaceContainerLow, shape)
                        .border(if (focused) 1.5.dp else 1.dp, if (focused) colors.primary else colors.outlineVariant, shape)
                        .padding(start = 14.dp, end = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ChatGlyph(0xe03a, size = 20, color = if (focused) colors.primary else colors.onSurfaceVariant)
                    BasicTextField(
                        query, onValueChange = { if (it.text.length <= 160) query = it },
                        modifier = Modifier.weight(1f).padding(start = 8.dp, end = 4.dp).testTag("settings-query")
                            .focusRequester(focus).onFocusChanged { focused = it.isFocused },
                        singleLine = true, textStyle = MaterialTheme.typography.bodyLarge.copy(fontSize = 15.sp, color = colors.onSurface),
                        cursorBrush = SolidColor(colors.primary),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(onSearch = { keyboard?.hide() }),
                        decorationBox = { field ->
                            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp),
                                contentAlignment = Alignment.CenterStart) {
                                if (query.text.isEmpty()) Text(strings.searchSettingsHint, fontSize = 15.sp, color = colors.onSurfaceVariant)
                                field()
                            }
                        },
                    )
                    if (query.text.isNotEmpty()) IconButton(
                        onClick = { fill("") }, modifier = Modifier.testTag("settings-clear"),
                    ) { ChatGlyph(0xe002, strings.commonClear, size = 18, color = colors.onSurfaceVariant) }
                }
            }
            if (query.text.isBlank()) {
                item(key = "common") {
                    val colors = MaterialTheme.colorScheme
                    Column(Modifier.padding(horizontal = 16.dp)) {
                        Text(strings.searchCommon, Modifier.padding(start = 12.dp, bottom = 8.dp).semantics { heading() },
                            color = DshThemeTokens.colors.textTertiary, style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            settingsSuggestions(strings).forEachIndexed { i, word ->
                                Surface(
                                    onClick = { fill(word) }, modifier = Modifier.testTag("settings-suggestion-$i"),
                                    shape = RoundedCornerShape(24.dp), color = colors.surfaceContainerLow,
                                ) {
                                    Text(word, Modifier.heightIn(min = 38.dp).padding(horizontal = 16.dp, vertical = 8.dp),
                                        fontSize = 14.sp)
                                }
                            }
                        }
                    }
                }
                if (recent.isNotEmpty()) item(key = "recent") {
                    val colors = MaterialTheme.colorScheme
                    DshSettingsSection(title = strings.searchRecent) {
                        recent.forEachIndexed { index, text ->
                            if (index != 0) DshSettingsDivider(indented = true)
                            DshSettingsRow(
                                text, Modifier.testTag("settings-recent-$index"),
                                leading = { ChatGlyph(0xe0ae, size = 18, color = colors.onSurfaceVariant) },
                                showChevron = false, onClick = { fill(text) },
                            )
                        }
                    }
                }
            } else if (hits.isEmpty()) {
                item {
                    DshSettingsSection {
                        Text(strings.searchNoResults, Modifier.padding(20.dp))
                        LocalAskGuide.current?.let { guide ->
                            val term = query.text.trim()
                            if (term.isNotEmpty()) DshSettingsRow(strings.searchAskAi(term),
                                Modifier.testTag("settings-ask"), showChevron = false, onClick = {
                                    keyboard?.hide()
                                    model.change { rememberSearch(term) }
                                    guide.question(GuideTopic.Overview, term)
                                })
                        }
                    }
                }
            } else {
                for (features in listOf(false, true)) {
                    val group = hits.filter { it.feature == features }
                    if (group.isEmpty()) continue
                    item(key = if (features) "features" else "settings") {
                        DshSettingsSection(title = if (features) strings.searchFeatures else strings.commonSettings) {
                            group.forEachIndexed { index, hit ->
                                if (index != 0) DshSettingsDivider()
                                DshSettingsRow(
                                    listOfNotNull(hit.title, hit.synonym).joinToString(" · "),
                                    Modifier.testTag("result-${hit.id}"), subtitle = hit.detail,
                                    enabled = hit.enabled, onClick = { open(hit) },
                                )
                            }
                        }
                    }
                }
            }
    }
    LaunchedEffect(focus) {
        if (first) {
            first = false
            runCatching { focus.requestFocus() }
            keyboard?.show()
        }
    }
    var displayedQuery by rememberSaveable { mutableStateOf(query.text) }
    LaunchedEffect(query.text) {
        if (displayedQuery != query.text) {
            list.scrollToItem(0)
            displayedQuery = query.text
        }
    }
}
