package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.kouzakiumi.dsh_pocket.chat.ChatGlyph
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject

/** All DM parts, rooms and members' hidden group sessions belong to the Bot inbox. */
internal fun JsonObject.botSessions(): Set<String> = buildSet {
    for (bot in rows("bots")) {
        bot.textValue("id")?.let(::add)
        bot.textValue("sessionId")?.let(::add)
        addAll(bot.ids("parts"))
    }
    for (room in rows("rooms")) {
        room.textValue("id")?.let(::add)
        addAll(room.ids("parts"))
    }
    removeAll { it.isBlank() }
}

/** One index per login. Revisions restart on every host boot. A null index means no Bot baseline. */
internal class BotSessionIndex {
    private var boot: String? = null
    private var revision: Int? = null
    private var requested: Int? = null
    private val updates = Channel<Unit>(Channel.CONFLATED)
    var owned by mutableStateOf<Set<String>?>(null)
        private set

    fun hello(data: JsonObject) {
        val id = data.textValue("boot") ?: return
        if (boot != id) {
            boot = id
            owned = null
            revision = null
        }
        refresh(data)
    }

    fun refresh(data: JsonObject) {
        val next = data.intField("revision")
        requested = next
        if (owned == null || next == null || next != revision) updates.trySend(Unit)
    }

    fun observe(id: String?, team: JsonObject) {
        if (id == null || id != boot || team.flag("unchanged") ||
            team["bots"] !is JsonArray && team["rooms"] !is JsonArray) return
        val next = team.intField("revision")
        val previous = revision
        if (previous != null && next != null && next < previous) return
        revision = next
        owned = team.botSessions()
    }

    suspend fun follow(client: BotClient, locale: () -> String) {
        for (event in updates) {
            delay(150)
            val id = boot ?: continue
            if (owned != null && requested != null && requested == revision) continue
            try {
                observe(id, client.state(locale()))
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { /* Preserve the current login's index until the next revision or hello. */ }
        }
    }
}

internal data class BotDrawerRows(val sessions: List<SessionSummary>, val showBots: Boolean, val running: Boolean)

internal fun botDrawerRows(
    rows: List<SessionSummary>, workspace: WorkspaceSnapshot?, workspaceId: String?, owned: Set<String>?,
): BotDrawerRows {
    if (workspace == null) return BotDrawerRows(emptyList(), false, false)
    if (owned == null) return BotDrawerRows(rows, false, false)
    val scope = workspaceId?.let { id ->
        workspace.workspaces.firstOrNull { it.workspaceId == id }?.sessionIds.orEmpty().toSet()
    }
    var show = scope == null
    var running = false
    val sessions = rows.filterNot { row ->
        val bot = row.sessionId in owned
        if (bot && !row.blank && !row.isSubagent && row.sessionId !in workspace.archivedIds &&
            (scope == null || row.sessionId in scope)) {
            show = true
            if (row.running) running = true
        }
        bot
    }
    return BotDrawerRows(sessions, show, running)
}

internal class BotDrawer(
    val sessions: List<SessionSummary>,
    val leading: (@Composable (closeDrawer: () -> Unit) -> Unit)?,
)

@Composable
internal fun BotAlerts?.drawer(
    sessions: List<SessionSummary>, workspace: WorkspaceSnapshot?, workspaceId: String?, s: L10n, onClick: () -> Unit,
): BotDrawer {
    val owned = this?.sessions?.owned
    val rows = remember(sessions, workspace, workspaceId, owned) { botDrawerRows(sessions, workspace, workspaceId, owned) }
    if (this == null || !rows.showBots) return BotDrawer(rows.sessions, null)
    val inbox = this.inbox
    return BotDrawer(rows.sessions) { close ->
        val unread = inbox.total
        val label = buildList {
            add("DS Bot")
            if (rows.running) add(s.shellCurrentlyRunning)
            if (unread > 0) add(s.shellUnreadCount(unread.toLong()))
        }.joinToString(s.shellSemanticsSeparator)
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp).heightIn(min = 44.dp)
                .clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { close(); onClick() }
                .testTag("dsbot-drawer").semantics { contentDescription = label }.padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
        ) {
            ChatGlyph(0xe0c4, size = 20, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("DS Bot", Modifier.weight(1f), fontSize = 15.sp, fontWeight = FontWeight.Medium,
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (rows.running) {
                val pulse = rememberInfiniteTransition(label = "DS Bot")
                val opacity by pulse.animateFloat(.5f, 1f, infiniteRepeatable(tween(950), RepeatMode.Reverse), label = "busy")
                Box(Modifier.size(7.dp).alpha(opacity).background(MaterialTheme.colorScheme.primary, CircleShape))
            }
            if (unread > 0) BotUnreadBadge(unread)
        }
    }
}

@Composable
internal fun BotUnreadBadge(count: Int, modifier: Modifier = Modifier) {
    Badge(modifier.sizeIn(minWidth = 20.dp, minHeight = 20.dp), containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary) {
        Text(if (count > 99) "99+" else count.toString(), style = MaterialTheme.typography.labelSmall)
    }
}
