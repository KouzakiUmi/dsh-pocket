package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.kouzakiumi.dsh_pocket.agent.headerAgents
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.design.DshThemeTokens
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.hive.HiveHostView
import io.github.kouzakiumi.dsh_pocket.hive.HiveWatchClient
import io.github.kouzakiumi.dsh_pocket.hive.roomSummaries
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
private fun HeaderKey(
    icon: Int, tag: String, label: String, count: Int, dot: Color?, hold: (() -> Unit)? = null, open: () -> Unit,
) {
    val chrome = DshThemeTokens.surfaces.chrome
    Surface(Modifier.height(44.dp).widthIn(min = 44.dp).clip(CircleShape)
        .combinedClickable(role = Role.Button, onClick = open, onLongClick = hold)
        .testTag(tag).semantics { contentDescription = label },
        shape = CircleShape, color = chrome.fallbackFill, border = BorderStroke(1.dp, chrome.hairline)) {
        Box(contentAlignment = Alignment.Center) {
            Row(Modifier.padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                ChatGlyph(icon, size = 18)
                if (count > 0) Text(count.toString(), style = MaterialTheme.typography.labelMedium)
            }
            if (dot != null) Box(Modifier.align(Alignment.TopEnd).padding(7.dp).size(6.dp).background(dot, CircleShape))
        }
    }
}

@Composable
internal fun SessionHeaderAgents(
    model: ChatHostModel, chat: Conversation, s: L10n, onTeam: () -> Unit, onChildren: () -> Unit,
) {
    val state = remember(chat, model.hostSessions) { headerAgents(chat.id, model.hostSessions) }
    if (!state.team && state.children == 0) return
    val n = state.children.toLong()
    val label = when {
        state.team -> if (n > 0) s.botsTeamMemberCount(n) else s.botsAgentTeam
        state.running > 0 -> s.botsSubagentRunningCount(n, state.running.toLong())
        else -> s.botsSubagentCount(n)
    }
    HeaderKey(if (state.team) 0xe0c9 else 0xe0a3, "header-agents", label, state.children,
        MaterialTheme.colorScheme.primary.takeIf { state.running > 0 }) {
        if (model.selection === chat && headerAgents(chat.id, model.hostSessions) == state) {
            if (state.team) onTeam() else onChildren()
        }
    }
}

internal data class HiveGlance(val room: String?, val title: String?, val waiting: Boolean, val busy: Boolean)

internal fun hiveGlance(view: HiveHostView, id: String?): HiveGlance? {
    if (view.agents.size < 2 && view.rooms.isEmpty()) return null
    val roomId = id?.let { session -> view.sessions.firstOrNull { it.key == "dsh/" + session }?.room }
    val rooms = view.roomSummaries()
    val room = rooms.firstOrNull { it.id == roomId }
    return HiveGlance(room?.id, room?.title, rooms.any { it.waitingCount > 0 } || view.sessions.any { it.waiting },
        view.sessions.any { it.busy })
}

/** Match hiveGlanceProvider: DSH-only users who never opened Hive start no Hive feed. */
@Composable
internal fun HiveHeaderButton(model: ChatHostModel, chat: Conversation?, s: L10n, open: (String?) -> Unit) {
    val carrier = model.agentCarrier ?: return
    val context = LocalContext.current.applicationContext
    val seen by produceState(false, carrier) {
        value = withContext(Dispatchers.IO) {
            runCatching { FlutterSharedPrefsStore(context).boolean("hive_seen") == true }.getOrDefault(false)
        }
    }
    if (!seen) return
    val mesh = io.github.kouzakiumi.dsh_pocket.hive.rememberHiveAcross()
    if (!mesh.loaded) return
    var client by remember(carrier, mesh.enabled) { mutableStateOf<HiveWatchClient?>(null) }
    LifecycleStartEffect(carrier, mesh.enabled) {
        val watch = HiveWatchClient(carrier, mesh.enabled)
        client = watch
        watch.start()
        onStopOrDispose {
            client = null
            watch.closeAsync()
        }
    }
    val watch = client ?: return
    val view by watch.view.collectAsStateWithLifecycle()
    val connected by watch.connected.collectAsStateWithLifecycle()
    if (!connected) return
    val glance = remember(view, chat) { hiveGlance(view, chat?.id) } ?: return
    fun visit(room: String?) {
        if (model.selection === chat && carrier === model.agentCarrier && client === watch &&
            watch.connected.value && hiveGlance(watch.view.value, chat?.id) == glance) open(room)
    }
    HeaderKey(0xe09c, "open-hive", glance.title?.let { s.hiveKeyRoom(it) } ?: s.hiveKeyTooltip, 0,
        when {
            glance.waiting -> MaterialTheme.colorScheme.primary
            glance.busy -> DshThemeTokens.colors.warning
            else -> null
        }, hold = if (glance.room == null) null else ({ visit(null) })) { visit(glance.room) }
}
