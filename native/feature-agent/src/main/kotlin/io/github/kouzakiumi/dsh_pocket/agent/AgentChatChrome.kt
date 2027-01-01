package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatAgentMark
import io.github.kouzakiumi.dsh_pocket.chat.chatAgentMarkName
import io.github.kouzakiumi.dsh_pocket.chat.ChatConnectionState
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.chat.ChatScreenState
import io.github.kouzakiumi.dsh_pocket.chat.ChatSuggestion
import io.github.kouzakiumi.dsh_pocket.chat.ChatWelcomeContent
import io.github.kouzakiumi.dsh_pocket.core.design.DshSettingsRow
import io.github.kouzakiumi.dsh_pocket.core.design.DshSheetGroup
import io.github.kouzakiumi.dsh_pocket.core.design.DshShapeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.design.dshGlassSurface
import io.github.kouzakiumi.dsh_pocket.core.design.ThemeEmptyLayout
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession

/** Only the route bound to this process can describe a running conversation. The next-chat
 * default may be a different account, while a live gateway can have changed since attach. */
internal fun AgentChat.modelChannel(live: List<AgentLiveSession>): String? {
    // Pi enables several providers at once. Its active model, never the list of enabled
    // providers (or the absence of a single activeChannel), identifies the current one.
    if (backendId == "acp:pi") {
        val id = capabilities.model ?: return null
        return capabilities.modelProvider ?: qualifiedProvider(backendId, id)
            ?: capabilities.models.singleOrNull { it.id == id }?.provider
    }
    val bound = channelName?.takeIf(String::isNotBlank) ?: capabilities.modelProvider
    // Legacy Hosts can reuse a session key on another account without a process ID.
    if (instanceId.isNullOrBlank()) return bound
    val row = live.singleOrNull {
        it.key == key && it.backendId == backendId && it.sessionId == sessionId &&
            it.instanceId == instanceId && it.catalogScope == catalogScope && it.quotaScope == quotaScope
    } ?: return bound
    return row.activeChannel?.text("name")?.takeIf(String::isNotBlank) ?: capabilities.modelProvider
}

internal val LocalAgentModelChannel = compositionLocalOf<String?> { null }

// Only these backends declare provider/model. Everything after the first slash is the model ID.
private fun qualifiedProvider(backend: String, id: String): String? =
    if (backend == "acp:pi" || backend == "acp:dsh") id.substringBefore('/', "").takeIf(String::isNotBlank)
    else null

private fun modelName(backend: String, id: String, route: String?, label: String = id): String {
    val raw = if (route != null && route == qualifiedProvider(backend, id)) id.substringAfter('/').ifBlank { id } else id
    // A Pi label may already be "model (provider)". Do not strip a normal qualifier such as
    // "(Preview)" or a second provider-like prefix from a nested vendor/model ID.
    val name = when {
        backend != "acp:pi" || route == null -> label
        label.endsWith(" ($route)") -> label.removeSuffix(" ($route)")
        label != id && label != raw && route == qualifiedProvider(backend, id) -> label.removePrefix("$route/")
        else -> label
    }
    return if (name.isBlank() || name == id) raw else name
}

internal fun AgentChat.modelRoute(
    id: String?, channel: String?, provider: String? = capabilities.modelProvider.takeIf { id == capabilities.model },
): String? {
    if (id.isNullOrBlank()) return null
    val source = provider ?: qualifiedProvider(backendId, id)
    val option = capabilities.models.singleOrNull {
        it.id == id && (source == null || it.provider == null || it.provider == source)
    }
    val route = source ?: option?.provider ?: channel
    val name = modelName(backendId, id, route, option?.label ?: id)
    val raw = modelName(backendId, id, route)
    val duplicate = name != raw && capabilities.models.any {
        it.id != id && (qualifiedProvider(backendId, it.id) ?: it.provider ?: route) == route &&
            modelName(backendId, it.id, route, it.label) == name
    }
    val model = if (duplicate) "$name ($raw)" else name
    return if (route.isNullOrBlank()) model else "$route · $model"
}

/** A child can run on another provider even with exactly the same model ID as the parent. */
internal fun AgentLane.modelRoute(backend: String): String? {
    val id = model?.takeIf(String::isNotBlank) ?: return null
    val route = provider ?: qualifiedProvider(backend, id) ?: return id
    return "$route · ${modelName(backend, id, route)}"
}

internal val AgentChat.folder: String?
    get() = cwd.trim().trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\').ifBlank { null }

/** Keep an empty conversation being restored distinct from a fresh prompt. */
internal val AgentChat.awaitingHistory: Boolean
    get() = connection == AgentConnection.Opening && (sessionId != null || key != null)

internal fun AgentChat.header(strings: L10n, backend: String, narrow: Boolean): ChatScreenState {
    val status = when (connection) {
        AgentConnection.Opening -> strings.agentOpeningSession
        AgentConnection.Reconnecting -> strings.chatReconnecting
        AgentConnection.Disconnected -> strings.chatDisconnected
        AgentConnection.Ended -> strings.agentAsleep
        AgentConnection.Connected -> when {
            stopping -> strings.commonStopping
            timeline.awaitingApproval -> strings.commonWaitingApproval
            timeline.awaitingAnswer -> strings.commonWaitingAnswer
            timeline.running -> strings.agentBackendRunning
            else -> backend
        }
    }
    val jobs = timeline.tasks.count { it.background && it.live }
    val details = listOfNotNull(
        status, channelName?.takeIf { it.isNotBlank() },
        if (jobs > 0) strings.chatHeaderJobs(jobs.toLong()) else null,
        if (narrow && timeline.items.isNotEmpty()) folder else null,
    )
    return ChatScreenState(
        title = title?.trim()?.takeIf { it.isNotEmpty() } ?: strings.commonNewChat,
        subtitle = details.joinToString(" · "),
        connection = when (connection) {
            AgentConnection.Opening -> ChatConnectionState.Connecting
            AgentConnection.Reconnecting -> ChatConnectionState.Reconnecting
            AgentConnection.Disconnected -> ChatConnectionState.Disconnected
            AgentConnection.Ended, AgentConnection.Connected -> ChatConnectionState.Connected
        },
        sessionReady = connection == AgentConnection.Connected,
    )
}


@Composable
internal fun AgentOverviewRows(
    chat: AgentChat, strings: L10n, onControls: (Boolean) -> Unit, onHandoff: (() -> Unit)?,
    hostLabel: String? = null,
) {
    val connected = chat.connection == AgentConnection.Connected
    val caps = chat.capabilities
    val model = listOfNotNull(
        chat.modelRoute(caps.model, LocalAgentModelChannel.current),
        caps.efforts.firstOrNull { it.id == caps.effort }?.label ?: caps.effort,
    ).joinToString(" · ")
    val transfer = connected && chat.key != null && onHandoff != null
    val startup = chat.timeline.startupInfo?.takeIf { chat.backendId == "acp:pi" }
    if (startup == null && !chat.hasModelPicker && model.isBlank() && !chat.showsMode && hostLabel.isNullOrBlank() &&
        chat.cwd.isBlank() && !transfer) return
    DshSheetGroup {
        if (chat.hasModelPicker || model.isNotBlank()) {
            DshSettingsRow(strings.agentControlModel, Modifier.testTag("agent-overview-model"),
                subtitleMaxLines = 6,
                subtitle = model.ifBlank { null }, leading = { ChatGlyph(0xe077, size = 20, color = MaterialTheme.colorScheme.primary) },
                onClick = if (connected && chat.hasModelPicker) ({ onControls(false) }) else null)
        }
        if (chat.showsMode) {
            val risky = isBypassMode(caps.mode)
            DshSettingsRow(strings.agentControlMode, Modifier.testTag("agent-overview-mode"),
                subtitle = caps.mode?.let { chat.modeLabel(strings, it) },
                leading = { ChatGlyph(if (risky) 0xe082 else 0xe083, size = 20,
                    color = if (risky) DshThemeTokens.colors.warning else MaterialTheme.colorScheme.primary) },
                danger = risky, onClick = if (connected && caps.modes.isNotEmpty()) ({ onControls(true) }) else null)
        }
        if (transfer) {
            DshSettingsRow(strings.agentHandoffTitle, Modifier.testTag(AgentHandoffTags.Open),
                leading = { ChatGlyph(0xe0a3, size = 20, color = MaterialTheme.colorScheme.primary) },
                enabled = !chat.sending && !chat.configuring, onClick = onHandoff)
        }
        if (chat.cwd.isNotBlank()) {
            var expanded by remember(chat.activity.attachment, chat.cwd, hostLabel) { mutableStateOf(false) }
            val summary = listOfNotNull(hostLabel?.takeIf { it.isNotBlank() }, chat.folder ?: chat.cwd).joinToString(" · ")
            DshSettingsRow(strings.engineFieldCwd, Modifier.testTag("agent-overview-location"), subtitle = summary,
                leading = { ChatGlyph(0xe089, size = 20, color = MaterialTheme.colorScheme.primary) },
                trailing = { ChatGlyph(if (expanded) 0xe008 else 0xe007, size = 18, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { expanded = !expanded })
            if (expanded) SelectionContainer {
                Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                    if (!hostLabel.isNullOrBlank()) Text(strings.remoteHost + " · " + hostLabel,
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(chat.cwd, Modifier.testTag("agent-overview-directory"), style = MaterialTheme.typography.bodyMedium)
                }
            }
        } else if (!hostLabel.isNullOrBlank()) DshSettingsRow(strings.remoteHost, subtitle = hostLabel,
            leading = { ChatGlyph(0xe07b, size = 20, color = MaterialTheme.colorScheme.primary) })
        if (startup != null) {
            var expanded by remember(chat.activity.attachment, startup) { mutableStateOf(false) }
            DshSettingsRow("Pi · " + strings.commonDetails, Modifier.testTag("agent-overview-startup"),
                leading = { ChatGlyph(0xe07b, size = 20, color = MaterialTheme.colorScheme.primary) },
                trailing = { ChatGlyph(if (expanded) 0xe008 else 0xe007, size = 18, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                onClick = { expanded = !expanded })
            if (expanded) SelectionContainer {
                Text(startup, Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp),
                    style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

internal fun agentMarkName(id: String, label: String) = chatAgentMarkName(id, label)

@Composable
internal fun AgentMark(id: String, label: String, size: Int = 30) = ChatAgentMark(id, label, size)

@Composable
private fun AgentWelcomeMark(id: String, label: String, compact: Boolean) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val dark = DshThemeTokens.isDark
    val size = if (compact) 34 else 44
    if (agentMarkName(id, label) == null) {
        val side = size + 8
        val scheme = MaterialTheme.colorScheme
        val shape = DshShapeTokens.cornerShape(style.scaleRadius(side * .3f), style = style.shapes.cornerStyle)
        val fill = when {
            style.pack != null -> surfaces.pill.fill
            dark -> Color.White.copy(alpha = .07f)
            else -> scheme.onSurface.copy(alpha = .05f)
        }
        val rim = when {
            style.pack != null -> surfaces.card.hairline
            dark -> Color.White.copy(alpha = .08f)
            else -> scheme.onSurface.copy(alpha = .06f)
        }
        Box(Modifier.size(side.dp).background(fill, shape).border(.5.dp, rim, shape).testTag("agent-welcome-initials")) {
            Box(Modifier.clearAndSetSemantics { }) {
                ChatAgentMark(id, label, side, tint = scheme.onSurfaceVariant)
            }
        }
    } else {
        Box(Modifier.size(size.dp).testTag("agent-welcome-mark")) {
            // Tint the mark's alpha mask, keeping the real image and its transparent edges intact.
            // Android before 12 cannot blur this layer, so avoid displaying a hard duplicate.
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                val ink = Color.Black.copy(alpha = if (dark) .45f else .16f)
                Box(Modifier.offset(y = (size * .06f).dp)
                    .blur((size * .09f).dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent { drawContent(); drawRect(ink, blendMode = BlendMode.SrcIn) }) {
                    AgentMark(id, label, size)
                }
            }
            AgentMark(id, label, size)
        }
    }
    Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AgentWelcome(
    chat: AgentChat,
    backend: String,
    strings: L10n,
    onSuggestion: (String) -> Unit,
    onControls: () -> Unit,
    onResetMode: () -> Unit,
    onWorkspace: (() -> Unit)? = null,
    onPickEngine: (() -> Unit)? = null,
    onSignIn: (() -> Unit)? = null,
) {
    val layout = DshThemeTokens.style.emptyState.layout
    val colors = DshThemeTokens.colors
    val accent = MaterialTheme.colorScheme.primary
    val suggestions = remember(strings, colors, accent) {
        with(strings) {
            listOf(
                ChatSuggestion(0xe01c, colors.success, agentSuggestExplain, agentSuggestExplainHint, agentSuggestExplainPrompt),
                ChatSuggestion(0xe0dc, colors.warning, agentSuggestFix, agentSuggestFixHint, agentSuggestFixPrompt),
                ChatSuggestion(0xe02a, accent, agentSuggestTests, agentSuggestTestsHint, agentSuggestTestsPrompt),
                ChatSuggestion(0xe091, colors.info, agentSuggestChanges, agentSuggestChangesHint, agentSuggestChangesPrompt),
            )
        }
    }
    val subtitle = when {
        chat.connection == AgentConnection.Opening -> strings.agentWelcomeStarting
        chat.backendId == "claude" -> strings.agentIntroClaude
        chat.backendId == "codex" -> strings.agentIntroCodex
        chat.backendId == "acp:agy" -> strings.agentIntroAgy
        chat.backendId == "acp:pi" -> strings.agentIntroPi
        else -> ""
    }
    val tips = buildList {
        add(strings.agentTipDetails)
        add(strings.agentTipHistory)
        add(strings.viewTipSlash)
        add(strings.viewTipContextRing)
        add(strings.viewTipQuickPanel)
        if (chat.steers) {
            add(strings.viewTipSteer)
            add(strings.viewTipMidRun)
        }
        if (chat.capabilities.imageLimits != null) add(strings.viewTipPasteImage)
    }
    ChatWelcomeContent(
        ready = chat.connection == AgentConnection.Connected && !chat.sending,
        title = backend, subtitle = subtitle, suggestions = suggestions, tips = tips,
        hero = { AgentWelcomeMark(chat.backendId, backend, layout == ThemeEmptyLayout.compact) },
        alwaysShowHero = true,
        onSuggestion = onSuggestion,
        options = {
            val alignment = if (layout == ThemeEmptyLayout.editorial) Alignment.Start else Alignment.CenterHorizontally
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp, alignment),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (onPickEngine != null) key(onPickEngine) {
                    WelcomeOption(AgentTags.PickEngine, 0xe077, backend, strings.agentBackendGroup + ": " + backend,
                        strings.viewNewChatChange, onPickEngine)
                }
                if (onSignIn != null) key(onSignIn) {
                    WelcomeOption(AgentTags.WelcomeSignIn, 0xe0b9, strings.commonSignIn,
                        strings.agentLoginTitle(backend), null, onSignIn)
                }
                if (isBypassMode(chat.capabilities.mode)) {
                    AgentControlChip(chat, strings, mode = true, onReset = onResetMode, onOpen = onControls)
                } else if (chat.capabilities.modes.isNotEmpty()) {
                    val mode = chat.capabilities.mode?.let { chat.modeLabel(strings, it) } ?: strings.commonDefault
                    val tag = if (chat.hasModelPicker) AgentControlTags.Mode else AgentControlTags.Open
                    WelcomeOption(tag, 0xe083, mode, strings.agentControlModeSemantics(mode),
                        strings.viewNewChatChange, onControls)
                }
                if (onWorkspace != null) {
                    val folder = chat.folder ?: chat.cwd.ifBlank { strings.viewEmptyHostDefaultDirectory }
                    WelcomeOption(AgentTags.Workspace, 0xe089, folder, strings.viewEmptyWorkspace(folder),
                        strings.viewEmptySwitchWorkspace, onWorkspace)
                } else chat.folder?.let { folder ->
                    Row(Modifier.widthIn(max = 190.dp).heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
                        ChatGlyph(0xe089, size = 14, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(folder, Modifier.padding(horizontal = 5.dp), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
    )
}

@Composable
private fun WelcomeOption(
    tag: String, icon: Int, label: String, description: String, hint: String?, open: () -> Unit,
) {
    val style = DshThemeTokens.style
    val surfaces = DshThemeTokens.surfaces
    val shape = style.pillShape(32f)
    val scheme = MaterialTheme.colorScheme
    Row(Modifier.widthIn(max = 190.dp).heightIn(min = 32.dp)
        .dshGlassSurface(shape, surfaces.pill)
        .testTag(tag).semantics { contentDescription = description }
        .clickable(role = Role.Button, onClickLabel = hint, onClick = open)
        .padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        ChatGlyph(icon, size = 14, color = scheme.primary)
        Spacer(Modifier.width(5.dp))
        Text(label, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge.copy(fontSize = 13.sp), color = scheme.onSurface)
        Spacer(Modifier.width(2.dp))
        ChatGlyph(0xe007, size = 14, color = scheme.onSurfaceVariant)
    }
}
