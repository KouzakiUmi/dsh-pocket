package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

// -----------------------------------------------------------------------------
// Draft models mirroring Dart `mcp_server_draft.dart`
// Sensitive values (tokens, secret env/header values) are never printed in
// `toString()`, never logged, and never persisted locally.
// -----------------------------------------------------------------------------

enum class McpTransport(val wire: String) {
    StreamableHttp("streamable-http"),
    Stdio("stdio"),
}

enum class McpAuthentication(val wire: String) {
    None("none"),
    Token("token"),
    OAuth("oauth"),
}

data class McpDraftRow(
    val key: String,
    val value: String = "",
    val secret: Boolean = false,
    val ref: String? = null,
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("key", key)
        put("value", value)
        put("secret", secret)
        if (ref != null) put("ref", ref)
    }

    override fun toString(): String =
        "McpDraftRow(key=$key, secret=$secret, hasRef=${ref != null})"
}

data class McpServerDraft(
    val name: String,
    val transport: McpTransport = McpTransport.StreamableHttp,
    val url: String = "",
    val headers: List<McpDraftRow> = emptyList(),
    val command: String = "",
    val args: List<String> = emptyList(),
    val env: List<McpDraftRow> = emptyList(),
    val cwd: String = "",
    val auth: McpAuthentication = McpAuthentication.None,
    val token: String = "",
    val tokenRef: String? = null,
    val clientId: String = "",
    val scope: String = "",
) {
    fun toJson(): JsonObject = buildJsonObject {
        put("name", name)
        put("transport", transport.wire)
        put("url", url)
        putJsonArray("headers") { headers.forEach { add(it.toJson()) } }
        put("command", command)
        putJsonArray("args") { args.forEach { add(it) } }
        putJsonArray("env") { env.forEach { add(it.toJson()) } }
        put("cwd", cwd)
        put("auth", auth.wire)
        put("token", token)
        if (tokenRef != null) put("tokenRef", tokenRef)
        put("clientId", clientId)
        put("scope", scope)
    }

    /** Redacts tokens, header values, and env values unconditionally. */
    override fun toString(): String =
        "McpServerDraft(name=$name, transport=${transport.wire}, auth=${auth.wire}, headers=${headers.size}, env=${env.size})"

    companion object {
        private val CREDENTIAL_REF = Regex("""^\$\{credential:([A-Za-z_][A-Za-z0-9_]*)\}$""")
        private val BEARER_REF = Regex("""^Bearer \$\{credential:([A-Za-z_][A-Za-z0-9_]*)\}$""")

        fun fromEntry(name: String, raw: JsonObject): McpServerDraft {
            val headersMap = raw.obj("headers") ?: JsonObject(emptyMap())
            val authKey = headersMap.keys.firstOrNull { it.equals("authorization", ignoreCase = true) }
            val bearerRef = authKey?.let { key ->
                BEARER_REF.matchEntire(headersMap[key].strOrNull().orEmpty())?.groupValues?.get(1)
            }
            val oauth = raw.obj("oauth") ?: JsonObject(emptyMap())
            val auth = when {
                bearerRef != null -> McpAuthentication.Token
                raw.containsKey("oauth") -> McpAuthentication.OAuth
                else -> McpAuthentication.None
            }
            val headerRows = headersMap.entries
                .filter { (key, _) -> bearerRef == null || key != authKey }
                .map { (key, value) -> parseRow(key, value.strOrNull().orEmpty()) }
            val envRows = (raw.obj("env") ?: JsonObject(emptyMap())).entries
                .map { (key, value) -> parseRow(key, value.strOrNull().orEmpty()) }
            return McpServerDraft(
                name = name,
                transport = if (raw.str("transport") == "stdio") McpTransport.Stdio else McpTransport.StreamableHttp,
                url = raw.str("url").orEmpty(),
                headers = headerRows,
                command = raw.str("command").orEmpty(),
                args = raw.arr("args")?.map { it.strOrNull().orEmpty() } ?: emptyList(),
                env = envRows,
                cwd = raw.str("cwd").orEmpty(),
                auth = auth,
                tokenRef = bearerRef,
                clientId = oauth.str("clientId").orEmpty(),
                scope = oauth.str("scope").orEmpty(),
            )
        }

        private fun parseRow(key: String, rawValue: String): McpDraftRow {
            val match = CREDENTIAL_REF.matchEntire(rawValue)
            return if (match == null) {
                McpDraftRow(key = key, value = rawValue)
            } else {
                McpDraftRow(key = key, secret = true, ref = match.groupValues[1])
            }
        }
    }
}

enum class McpDraftProblem {
    NameRequired,
    NameInvalid,
    NameOAuthInvalid,
    NameTaken,
    UrlRequired,
    UrlInvalid,
    CommandRequired,
    TokenRequired,
    AuthorizationHeaderConflict,
    RowKeyMissing,
    RowKeyReserved,
    RowKeyDuplicate,
    RowSecretMissing,
}

private val NAME_REGEX = Regex("^[A-Za-z0-9_-]{1,32}$")
private val OAUTH_NAME_REGEX = Regex("^[a-z][a-z0-9-]{0,31}$")

fun normalizeMcpKey(raw: String): String =
    raw.trim().lowercase().replace('-', '_')

fun validateMcpDraft(
    draft: McpServerDraft,
    existingNames: Set<String> = emptySet(),
    editingName: String? = null,
): List<McpDraftProblem> {
    val problems = ArrayList<McpDraftProblem>()
    val trimmedName = draft.name.trim()
    when {
        trimmedName.isEmpty() -> problems.add(McpDraftProblem.NameRequired)
        draft.transport == McpTransport.StreamableHttp &&
            draft.auth == McpAuthentication.OAuth &&
            !OAUTH_NAME_REGEX.matches(trimmedName) -> problems.add(McpDraftProblem.NameOAuthInvalid)
        !NAME_REGEX.matches(trimmedName) -> problems.add(McpDraftProblem.NameInvalid)
    }
    if (trimmedName.isNotEmpty() && editingName == null) {
        val normalized = normalizeMcpKey(trimmedName)
        if (existingNames.any { normalizeMcpKey(it) == normalized }) {
            problems.add(McpDraftProblem.NameTaken)
        }
    }

    when (draft.transport) {
        McpTransport.StreamableHttp -> {
            val url = draft.url.trim()
            if (url.isEmpty()) {
                problems.add(McpDraftProblem.UrlRequired)
            } else if (!url.startsWith("http://") && !url.startsWith("https://")) {
                problems.add(McpDraftProblem.UrlInvalid)
            }
            if (draft.auth == McpAuthentication.Token && draft.token.isBlank() && draft.tokenRef == null) {
                problems.add(McpDraftProblem.TokenRequired)
            }
            if ((draft.auth == McpAuthentication.Token || draft.auth == McpAuthentication.OAuth) &&
                draft.headers.any { it.key.trim().equals("authorization", ignoreCase = true) }
            ) {
                problems.add(McpDraftProblem.AuthorizationHeaderConflict)
            }
            validateRows(draft.headers, problems)
        }
        McpTransport.Stdio -> {
            if (draft.command.isBlank()) {
                problems.add(McpDraftProblem.CommandRequired)
            }
            validateRows(draft.env, problems)
        }
    }
    return problems.distinct()
}

private fun validateRows(rows: List<McpDraftRow>, out: MutableList<McpDraftProblem>) {
    val seen = HashSet<String>()
    for (row in rows) {
        val key = row.key.trim()
        if (key.isEmpty()) {
            out.add(McpDraftProblem.RowKeyMissing)
            continue
        }
        if (key == "__jsExpr") {
            out.add(McpDraftProblem.RowKeyReserved)
        }
        val norm = normalizeMcpKey(key)
        if (!seen.add(norm)) {
            out.add(McpDraftProblem.RowKeyDuplicate)
        }
        if (row.secret && row.value.isBlank() && row.ref == null) {
            out.add(McpDraftProblem.RowSecretMissing)
        }
    }
}

// -----------------------------------------------------------------------------
// Server models mirroring `mcp_servers_api.dart` and `custom_mcp_api.dart`
// -----------------------------------------------------------------------------

data class McpManagedServer(
    val name: String,
    val configured: Boolean,
    val state: String,
    val reason: String? = null,
    val lastError: String? = null,
    val toolCount: Int? = null,
) {
    companion object {
        fun fromJson(json: JsonElement?): McpManagedServer? {
            val map = json as? JsonObject ?: return null
            val name = map.str("name") ?: return null
            val configured = map.bool("configured") ?: return null
            val status = map.obj("status") ?: return null
            val state = status.str("state") ?: return null
            return McpManagedServer(
                name = name,
                configured = configured,
                state = state,
                reason = status.str("reason"),
                lastError = status.str("lastError"),
                toolCount = status.int("toolCount"),
            )
        }
    }
}

data class CustomMcpServer(
    val id: String,
    val name: String,
    val inherited: Boolean,
    val state: String,
    val raw: JsonObject? = null,
    val error: String? = null,
) {
    val enabled: Boolean get() = state == "on"
    val editableDraft: McpServerDraft? get() = raw?.let { McpServerDraft.fromEntry(name, it) }

    override fun toString(): String =
        "CustomMcpServer(id=$id, name=$name, inherited=$inherited, state=$state)"

    companion object {
        fun fromJson(json: JsonElement?): CustomMcpServer? {
            val map = json as? JsonObject ?: return null
            val id = map.str("id") ?: return null
            val name = map.str("name") ?: return null
            val inherited = map.bool("inherited") ?: return null
            val state = map.str("state") ?: return null
            return CustomMcpServer(
                id = id,
                name = name,
                inherited = inherited,
                state = state,
                raw = map.obj("raw"),
                error = map.str("error"),
            )
        }
    }
}

data class CustomMcpServerList(
    val available: Boolean,
    val revision: String? = null,
    val servers: List<CustomMcpServer> = emptyList(),
) {
    companion object {
        fun fromJson(json: JsonElement?): CustomMcpServerList {
            val map = json as? JsonObject ?: return CustomMcpServerList(available = false)
            if (map.bool("available") == false) return CustomMcpServerList(available = false)
            val revision = map.str("revision")
                ?: throw DshProtocolException("connectors/watchServers: missing revision")
            val servers = map.arr("servers")?.mapNotNull(CustomMcpServer::fromJson) ?: emptyList()
            return CustomMcpServerList(available = true, revision = revision, servers = servers)
        }
    }
}

// -----------------------------------------------------------------------------
// Capabilities, gateway, and controller
// -----------------------------------------------------------------------------

data class McpHostCapabilities(
    val canListCustom: Boolean = false,
    val canSave: Boolean = false,
    val canRemove: Boolean = false,
    val canToggle: Boolean = false,
    val canRestartManaged: Boolean = false,
) {
    val canManage: Boolean get() = canListCustom || canSave || canToggle
}

internal interface McpSettingsGateway {
    fun capabilities(): McpHostCapabilities
    suspend fun listCustomServers(): CustomMcpServerList?
    suspend fun saveServer(draft: McpServerDraft, revision: String, id: String?)
    suspend fun removeServer(id: String, revision: String)
    suspend fun setServerEnabled(id: String, enabled: Boolean, revision: String)
}

internal class CarrierMcpSettingsGateway(
    private val carrier: DshCarrier,
) : McpSettingsGateway {
    override fun capabilities(): McpHostCapabilities = McpHostCapabilities(
        canListCustom = carrier.allowsEndpoint(EP_WATCH_SERVERS),
        canSave = carrier.allowsEndpoint(EP_SAVE_SERVER),
        canRemove = carrier.allowsEndpoint(EP_REMOVE_SERVER),
        canToggle = carrier.allowsEndpoint(EP_SET_ENABLED),
        canRestartManaged = carrier.allowsEndpoint(EP_RESTART_MANAGED),
    )

    override suspend fun listCustomServers(): CustomMcpServerList? {
        if (!capabilities().canListCustom) return null
        val result = try {
            call(EP_WATCH_SERVERS, JsonObject(emptyMap()))
        } catch (error: DshRemoteException) {
            if (error.code == "METHOD_NOT_ALLOWED" || error.code == "gateway/invocation-unavailable") {
                return null
            }
            throw error
        } ?: return null
        return CustomMcpServerList.fromJson(result)
    }

    override suspend fun saveServer(draft: McpServerDraft, revision: String, id: String?) {
        call(
            EP_SAVE_SERVER,
            buildJsonObject {
                put("draft", draft.toJson())
                put("revision", revision)
                if (id != null) put("id", id)
            },
        )
    }

    override suspend fun removeServer(id: String, revision: String) {
        call(
            EP_REMOVE_SERVER,
            buildJsonObject {
                put("id", id)
                put("revision", revision)
            },
        )
    }

    override suspend fun setServerEnabled(id: String, enabled: Boolean, revision: String) {
        call(
            EP_SET_ENABLED,
            buildJsonObject {
                put("id", id)
                put("enabled", enabled)
                put("revision", revision)
            },
        )
    }

    private suspend fun call(endpoint: String, args: JsonObject): JsonElement? =
        when (val res = carrier.call(endpoint, args)) {
            is DshRpcResult.Ok -> res.value
            is DshRpcResult.Error -> throw res.error
        }

    companion object {
        const val EP_WATCH_SERVERS = "connectors/watchServers"
        const val EP_SAVE_SERVER = "connectors/saveServer"
        const val EP_REMOVE_SERVER = "connectors/removeServer"
        const val EP_SET_ENABLED = "connectors/setServerEnabled"
        const val EP_RESTART_MANAGED = "mcpManager/restart"
    }
}

sealed interface McpPageMode {
    data object List : McpPageMode
    data class Edit(val editingId: String? = null, val editingName: String? = null) : McpPageMode
}

data class McpSettingsState(
    val capabilities: McpHostCapabilities = McpHostCapabilities(),
    val page: McpPageMode = McpPageMode.List,
    val available: Boolean = true,
    val revision: String? = null,
    val servers: List<CustomMcpServer> = emptyList(),
    val draft: McpServerDraft = McpServerDraft(name = ""),
    val problems: List<McpDraftProblem> = emptyList(),
    val loading: Boolean = false,
    val saving: Boolean = false,
    val busyIds: Set<String> = emptySet(),
    val error: String? = null,
    val conflict: Boolean = false,
    val savedNotice: Boolean = false,
) {
    override fun toString(): String =
        "McpSettingsState(page=$page, available=$available, servers=${servers.size}, problems=${problems.size})"
}

/**
 * Coordinates MCP server listing, revision-checked toggles/saves/removals,
 * inherited-row protection, secret redaction, and cancellation on dispose.
 */
internal class McpSettingsController(
    private val gateway: McpSettingsGateway,
    private val scope: CoroutineScope,
) {
    private val _state = MutableStateFlow(McpSettingsState(capabilities = gateway.capabilities()))
    val state: StateFlow<McpSettingsState> = _state.asStateFlow()

    @Volatile
    private var cancelled = false
    private var generation = 0
    private var loadJob: Job? = null

    fun load() {
        val caps = gateway.capabilities()
        if (cancelled) return
        if (!caps.canListCustom) {
            _state.update { it.copy(capabilities = caps, available = false, loading = false) }
            return
        }
        loadJob?.cancel()
        val gen = ++generation
        _state.update { it.copy(capabilities = caps, loading = true, error = null) }
        loadJob = scope.launch {
            try {
                val list = gateway.listCustomServers()
                if (cancelled || gen != generation) return@launch
                if (list == null || !list.available) {
                    _state.update {
                        it.copy(available = false, revision = null, servers = emptyList(), loading = false)
                    }
                } else {
                    _state.update {
                        it.copy(
                            available = true,
                            revision = list.revision,
                            servers = list.servers,
                            loading = false,
                            conflict = false,
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(loading = false, error = error.message?.takeIf { m -> m.isNotBlank() } ?: "")
                }
            }
        }
    }

    fun startAdd() {
        if (cancelled || !_state.value.capabilities.canSave) return
        _state.update {
            it.copy(
                page = McpPageMode.Edit(),
                draft = McpServerDraft(name = ""),
                problems = emptyList(),
                error = null,
                conflict = false,
                savedNotice = false,
            )
        }
    }

    fun startEdit(server: CustomMcpServer) {
        if (cancelled || !_state.value.capabilities.canSave) return
        val draft = server.editableDraft ?: return
        _state.update {
            it.copy(
                page = McpPageMode.Edit(editingId = server.id, editingName = server.name),
                draft = draft,
                problems = emptyList(),
                error = null,
                conflict = false,
                savedNotice = false,
            )
        }
    }

    fun updateDraft(transform: (McpServerDraft) -> McpServerDraft) {
        if (cancelled) return
        _state.update {
            it.copy(
                draft = transform(it.draft),
                problems = emptyList(),
                error = null,
            )
        }
    }

    fun navigateBack(): Boolean {
        if (_state.value.page is McpPageMode.Edit) {
            _state.update {
                it.copy(page = McpPageMode.List, problems = emptyList(), error = null)
            }
            return true
        }
        return false
    }

    fun validateCurrent(): Boolean {
        val current = _state.value
        val edit = current.page as? McpPageMode.Edit ?: return false
        val problems = validateMcpDraft(
            draft = current.draft,
            existingNames = current.servers.mapTo(HashSet()) { it.name },
            editingName = edit.editingName,
        )
        _state.update { it.copy(problems = problems) }
        return problems.isEmpty()
    }

    /** Saves validated draft using latest revision and refreshes the list afterwards. Never auto-retries. */
    fun saveDraft() {
        val current = _state.value
        val edit = current.page as? McpPageMode.Edit ?: return
        val revision = current.revision ?: return
        if (cancelled || current.saving || !validateCurrent()) return
        val gen = generation
        _state.update { it.copy(saving = true, error = null, conflict = false) }
        scope.launch {
            try {
                gateway.saveServer(current.draft, revision = revision, id = edit.editingId)
                if (cancelled || gen != generation) return@launch
                val refreshed = gateway.listCustomServers()
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        saving = false,
                        page = McpPageMode.List,
                        draft = McpServerDraft(name = ""),
                        revision = refreshed?.revision ?: it.revision,
                        servers = refreshed?.servers ?: it.servers,
                        savedNotice = true,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: DshRemoteException) {
                if (cancelled || gen != generation) return@launch
                val isConflict = error.code.contains("conflict", ignoreCase = true)
                _state.update {
                    it.copy(
                        saving = false,
                        conflict = isConflict,
                        error = if (isConflict) null else error.message.takeIf { m -> m.isNotBlank() },
                    )
                }
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(saving = false, error = error.message?.takeIf { m -> m.isNotBlank() } ?: "")
                }
            }
        }
    }

    fun toggleServer(server: CustomMcpServer, enabled: Boolean) {
        val revision = _state.value.revision ?: return
        if (cancelled || !_state.value.capabilities.canToggle || server.id in _state.value.busyIds) return
        val gen = generation
        _state.update { it.copy(busyIds = it.busyIds + server.id, error = null, conflict = false) }
        scope.launch {
            try {
                gateway.setServerEnabled(server.id, enabled, revision)
                if (cancelled || gen != generation) return@launch
                val refreshed = gateway.listCustomServers()
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        busyIds = it.busyIds - server.id,
                        revision = refreshed?.revision ?: it.revision,
                        servers = refreshed?.servers ?: it.servers,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: DshRemoteException) {
                if (cancelled || gen != generation) return@launch
                val isConflict = error.code.contains("conflict", ignoreCase = true)
                _state.update {
                    it.copy(
                        busyIds = it.busyIds - server.id,
                        conflict = isConflict,
                        error = if (isConflict) null else error.message.takeIf { m -> m.isNotBlank() },
                    )
                }
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        busyIds = it.busyIds - server.id,
                        error = error.message?.takeIf { m -> m.isNotBlank() } ?: "",
                    )
                }
            }
        }
    }

    /** Removes a non-inherited server using the current revision. Inherited rows are rejected. */
    fun removeServer(server: CustomMcpServer) {
        val revision = _state.value.revision ?: return
        if (cancelled || server.inherited || !_state.value.capabilities.canRemove) return
        if (server.id in _state.value.busyIds) return
        val gen = generation
        _state.update { it.copy(busyIds = it.busyIds + server.id, error = null, conflict = false) }
        scope.launch {
            try {
                gateway.removeServer(server.id, revision)
                if (cancelled || gen != generation) return@launch
                val refreshed = gateway.listCustomServers()
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        busyIds = it.busyIds - server.id,
                        revision = refreshed?.revision ?: it.revision,
                        servers = refreshed?.servers ?: it.servers,
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (error: DshRemoteException) {
                if (cancelled || gen != generation) return@launch
                val isConflict = error.code.contains("conflict", ignoreCase = true)
                _state.update {
                    it.copy(
                        busyIds = it.busyIds - server.id,
                        conflict = isConflict,
                        error = if (isConflict) null else error.message.takeIf { m -> m.isNotBlank() },
                    )
                }
            } catch (error: Throwable) {
                if (cancelled || gen != generation) return@launch
                _state.update {
                    it.copy(
                        busyIds = it.busyIds - server.id,
                        error = error.message?.takeIf { m -> m.isNotBlank() } ?: "",
                    )
                }
            }
        }
    }

    fun dismissBanner() {
        if (cancelled) return
        _state.update { it.copy(error = null, conflict = false, savedNotice = false) }
    }

    fun cancel() {
        if (cancelled) return
        cancelled = true
        generation += 1
        loadJob?.cancel()
        loadJob = null
    }
}

private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
private fun JsonObject.str(key: String): String? = this[key].strOrNull()
private fun JsonObject.bool(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
private fun JsonObject.int(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.toInt()
private fun JsonElement?.strOrNull(): String? =
    (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
