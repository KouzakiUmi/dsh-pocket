package io.github.kouzakiumi.dsh_pocket.shell

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavBackStackEntry
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.settings.detectionTimedOut
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

/** Only a result from a live selector enters here. Drawer hints never prompt for login. */
internal data class SelectedBackend(
    val row: AgentBackendInfo?, val details: Boolean = false, val newChat: Boolean = false,
) {
    val chooseAfterLogin get() = row != null && !details && row.installed && !row.unchecked &&
        !row.detectionTimedOut && row.signInMissing
    val needsPage get() = row != null && (details || row.unchecked || row.detectionTimedOut ||
        !row.installed || chooseAfterLogin)
}

internal class EnginePickerRequest(
    private val createNewChat: Boolean = true,
    private val isCurrent: (() -> Boolean)? = null,
) {
    fun resolve(destination: Any): Any? {
        if (isCurrent == null) return destination
        if (!isCurrent()) return null
        return if (createNewChat && destination is SelectedBackend && !destination.needsPage)
            destination.copy(newChat = true) else destination
    }
}

/** A single explicit tap, scoped to its destination entry. Never restore a create/attach from disk. */
internal class AgentVisit : ViewModel() {
    private var host by mutableStateOf<DshCarrier?>(null)
    var backend by mutableStateOf<String?>(null)
        private set
    var live by mutableStateOf<AgentLiveSession?>(null)
        private set

    var choose = false
        private set

    var browseOnly by mutableStateOf(false)
        private set

    private var loginChoice = false

    fun takeLoginChoice(carrier: DshCarrier, id: String): Boolean {
        if (!ownedBy(carrier) || backend != id || !loginChoice) return false
        loginChoice = false
        return true
    }

    fun select(carrier: DshCarrier, id: String, session: AgentLiveSession? = null, choose: Boolean = false,
               fromLogin: Boolean = false, browseOnly: Boolean = false) {
        this.browseOnly = browseOnly && session == null && !choose && !fromLogin
        loginChoice = fromLogin && session == null && !choose
        host = carrier
        this.choose = choose && session == null
        backend = id
        live = session
    }

    fun ownedBy(carrier: DshCarrier) = host === carrier

    companion object {
        fun of(entry: NavBackStackEntry) = ViewModelProvider(entry)[AgentVisit::class.java]
    }
}
