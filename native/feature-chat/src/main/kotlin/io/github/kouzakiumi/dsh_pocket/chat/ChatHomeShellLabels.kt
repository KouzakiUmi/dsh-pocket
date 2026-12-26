package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.Immutable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonClear
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonNewChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonOther
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonPin
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRetry
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonRunning
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonSettings
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonUntitledChat
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.commonYesterday
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteWorkspace
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteWorkspaceAllChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteWorkspaceManage
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteWorkspaceSwitcherSemantics
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellChatList
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellChatsLoadFailed
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellLoadingChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellNoChatsYet
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellNoMatchingChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellPending
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellSearchChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellSearchDifferentKeywords
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellUnread
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellWorkspaceNewChatsHint
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.shellWorkspaceNoChats
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateDrawerEarlier
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateDrawerThisWeek
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateDrawerToday

/** Every string the home shell shows or announces. */
@Immutable
data class ChatHomeLabels(
    val chatList: String,
    val newChat: String,
    val settings: String,
    val search: String,
    val clearSearch: String,
    val workspace: String,
    val allChats: String,
    val manageWorkspaces: String,
    val switchWorkspace: (name: String) -> String,
    val untitled: String,
    val pinned: String,
    val other: String,
    val today: String,
    val yesterday: String,
    val thisWeek: String,
    val earlier: String,
    val running: String,
    val pending: String,
    val unread: String,
    val loading: String,
    val loadFailed: String,
    val retry: String,
    val noChats: String,
    val noMatches: String,
    val noMatchesHint: String,
    val workspaceEmpty: String,
    val workspaceEmptyHint: String,
) {
    companion object {
        fun from(l10n: L10n) = ChatHomeLabels(
            chatList = l10n.shellChatList,
            newChat = l10n.commonNewChat,
            settings = l10n.commonSettings,
            search = l10n.shellSearchChats,
            clearSearch = l10n.commonClear,
            workspace = l10n.remoteWorkspace,
            allChats = l10n.remoteWorkspaceAllChats,
            manageWorkspaces = l10n.remoteWorkspaceManage,
            switchWorkspace = { l10n.remoteWorkspaceSwitcherSemantics(it) },
            untitled = l10n.commonUntitledChat,
            pinned = l10n.commonPin,
            other = l10n.commonOther,
            today = l10n.stateDrawerToday,
            yesterday = l10n.commonYesterday,
            thisWeek = l10n.stateDrawerThisWeek,
            earlier = l10n.stateDrawerEarlier,
            running = l10n.commonRunning,
            pending = l10n.shellPending,
            unread = l10n.shellUnread,
            loading = l10n.shellLoadingChats,
            loadFailed = l10n.shellChatsLoadFailed,
            retry = l10n.commonRetry,
            noChats = l10n.shellNoChatsYet,
            noMatches = l10n.shellNoMatchingChats,
            noMatchesHint = l10n.shellSearchDifferentKeywords,
            workspaceEmpty = l10n.shellWorkspaceNoChats,
            workspaceEmptyHint = l10n.shellWorkspaceNewChatsHint,
        )
    }
}
