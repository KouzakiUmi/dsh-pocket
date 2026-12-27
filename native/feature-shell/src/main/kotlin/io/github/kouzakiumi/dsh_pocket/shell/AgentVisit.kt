package io.github.kouzakiumi.dsh_pocket.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.navigation.NavBackStackEntry
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentLiveSession
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier

/** A single explicit tap, scoped to its destination entry. Never restore a create/attach from disk. */
internal class AgentVisit : ViewModel() {
    private var host: DshCarrier? = null
    var backend: String? = null
        private set
    var live: AgentLiveSession? = null
        private set

    fun select(carrier: DshCarrier, id: String, session: AgentLiveSession? = null) {
        host = carrier
        backend = id
        live = session
    }

    fun ownedBy(carrier: DshCarrier) = host === carrier

    companion object {
        fun of(entry: NavBackStackEntry) = ViewModelProvider(entry)[AgentVisit::class.java]
    }
}
