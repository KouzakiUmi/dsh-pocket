package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.kouzakiumi.dsh_pocket.core.protocol.SessionSummary
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceSnapshot
import io.github.kouzakiumi.dsh_pocket.settings.WebLaunch

/** The token changes only for an explicit navigation. A web page reporting its selection must
 * never cause a re-load or start a second, native main-session reader. */
internal class WebVisit(var session: String?, val newChat: Boolean = false) {
    // The visit survives a settings detour. Discard this request with the visit
    // on login or mode changes, even if the same host is selected again later.
    var launch by mutableStateOf<WebLaunch?>(null)
        private set

    fun request(value: WebLaunch) { launch = value }
    fun delivered(value: WebLaunch) { if (launch === value) launch = null }
}

/** Owned by one authenticated login. No WebView storage or navigation crosses login generations. */
internal class WebHomeTransfer {
    var web = false
        private set
    var visit by mutableStateOf<WebVisit?>(null)
        private set
    private var shownNative = false
    private var active = false
    private var pending: String? = null

    fun start(
        showWeb: Boolean, nativeId: String?, retireNative: () -> Unit, resumeNative: () -> Unit,
    ) {
        if (showWeb != web) {
            if (showWeb) {
                // Retire the reader (and save the draft) before publishing a page.
                retireNative()
                if (shownNative) visit = WebVisit(nativeId, newChat = nativeId == null)
            } else {
                if (visit != null) resumeNative()
                visit = null
            }
            web = showWeb
            pending = null
        }
        if (!showWeb) shownNative = true
        active = showWeb
    }

    fun pause() { active = false }

    var workspaceInNative by mutableStateOf(false)
        private set

    /** No Web or relay bridge can target a workspace. Retire its visit before opening the
     * native composer and forget the previous selection, including a pending Web report. */
    fun workspaceDraft(state: ChatViewState) {
        if (!web) return
        workspaceInNative = true
        start(false, null, {}, {})
        state.select(null)
    }

    fun resumeWebChoice() { workspaceInNative = false }

    fun navigate(id: String) {
        check(web && active)
        pending = null
        visit = WebVisit(id)
    }

    fun resolve(
        state: ChatViewState, rows: List<SessionSummary>, registry: WorkspaceSnapshot,
    ) {
        if (!web || !active) return
        // WebViews use an ephemeral profile for each login. Rehydrate only a verified
        // host-owned selection. A cold start with no selection must not click New chat.
        if (visit == null) visit = WebVisit(state.takeRestore(rows, registry))
        val page = visit ?: return
        val candidate = pending
        if (candidate != null) {
            pending = null
            if (canOpenSavedChat(candidate, rows, registry)) {
                page.session = candidate
                state.select(candidate)
            }
        }
        if (page.session?.let { !canOpenSavedChat(it, rows, registry) } == true) {
            page.session = null
            state.select(null)
        }
    }

    /** True only for a previously unseen id, so a newly created web chat gets one directory
     * refresh. Never send a web-supplied address to any session endpoint. */
    fun report(
        page: WebVisit, id: String?, state: ChatViewState,
        rows: List<SessionSummary>, registry: WorkspaceSnapshot?,
    ): Boolean {
        if (!web || !active || visit !== page) return false
        if (id == null) {
            pending = null
            if (page.session != null) {
                page.session = null
                state.select(null)
            }
            return false
        }
        if (id.isBlank() || id.length > 1024 || id != id.trim() || id.any(Char::isISOControl)) return false
        if (registry != null && canOpenSavedChat(id, rows, registry)) {
            pending = null
            if (id != page.session) {
                page.session = id
                state.select(id)
            }
            return false
        }
        if (id == pending) return false
        pending = id
        return true
    }
}
