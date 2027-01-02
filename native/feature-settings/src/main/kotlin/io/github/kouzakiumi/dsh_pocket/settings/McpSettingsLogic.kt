package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshClosedException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshProtocolException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRemoteException
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshRpcResult
import io.github.kouzakiumi.dsh_pocket.core.protocol.readWhenReady
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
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

/** A transient manager handoff. Neither the operation id nor its URL belongs in logs or drafts. */
class McpAuthorizationAttempt internal constructor(
    internal val id: String, internal val phase: String, internal val url: String?,
) {
    override fun toString() = "McpAuthorizationAttempt(redacted)"
}

data class McpManagedServer(
    val name: String,
    val configured: Boolean,
    val state: String,
    val reason: String? = null,
    val lastError: String? = null,
    val toolCount: Int? = null,
    val authorization: McpAuthorizationAttempt? = null,
) {
    override fun toString() = "McpManagedServer(configured=$configured, state=$state, toolCount=$toolCount)"

    companion object {
        fun fromJson(json: JsonElement?): McpManagedServer? {
            val map = json as? JsonObject ?: return null
            val name = map.str("name") ?: return null
            val configured = map.bool("configured") ?: return null
            val status = map.obj("status") ?: return null
            val state = status.str("state") ?: return null
            val authorization = map.obj("authorization")?.let { attempt ->
                val id = attempt.str("id")?.takeIf { it.isNotBlank() } ?: return@let null
                val phase = attempt.str("phase")?.takeIf { it.isNotBlank() } ?: return@let null
                McpAuthorizationAttempt(id, phase, connectorAuthorizationUrl(attempt.str("authorizationUrl")))
            }
            return McpManagedServer(
                name = name,
                configured = configured,
                state = state,
                reason = status.str("reason"),
                lastError = status.str("lastError"),
                toolCount = status.int("toolCount"),
                authorization = authorization,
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
            fun invalid(): Nothing = throw DshProtocolException("Invalid MCP server snapshot")
            val map = json as? JsonObject ?: invalid()
            if (map.bool("available") == false) return CustomMcpServerList(available = false)
            if (map.bool("available") != true) invalid()
            val revision = map.str("revision")?.takeIf { it.isNotBlank() } ?: invalid()
            val servers = map.arr("servers")?.map { CustomMcpServer.fromJson(it) ?: invalid() } ?: invalid()
            if (servers.any { it.name.isBlank() || it.id.isBlank() } || servers.distinctBy { it.id }.size != servers.size) invalid()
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
    fun customServers(): Flow<CustomMcpServerList?> = flow { emit(listCustomServers()) }
    suspend fun canEnable() = false
    suspend fun enable(): CustomMcpServerList? = null
    suspend fun saveServer(draft: McpServerDraft, revision: String, id: String?)
    suspend fun removeServer(id: String, revision: String)
    suspend fun setServerEnabled(id: String, enabled: Boolean, revision: String)
}

internal class CarrierMcpSettingsGateway(
    private val carrier: DshCarrier,
    private val current: () -> Boolean = { true },
) : McpSettingsGateway {
    private val plugins = CarrierPluginSettingsGateway(carrier, current)
    private var preview: McpImportPlan? = null
    val canImport: Boolean get() = carrier.allowsEndpoint(EP_SCAN) && carrier.allowsEndpoint(EP_IMPORT)

    suspend fun scanImports(allowEnable: Boolean = true): McpImportPlan {
        preview = null
        if (!current() || !canImport) throw DshClosedException()
        // Rechecking an uncertain import must be read-only, even if Connectors disappeared.
        val list = if (allowEnable) enable() else listCustomServers()
        if (list?.available != true) invalidMcp()
        val value = if (allowEnable) readWhenReady({ current() && canImport }) { call(EP_SCAN, buildJsonObject {}) }
            else call(EP_SCAN, buildJsonObject {})
        currentCoroutineContext().ensureActive()
        if (!current() || !canImport) throw DshClosedException()
        return McpImportPlan.fromJson(value).also { preview = it }
    }

    fun dismissImport() { preview = null }

    suspend fun importServers(plan: McpImportPlan, picked: Set<String>): Map<String, String> {
        if (!current() || !canImport || preview !== plan) throw DshClosedException()
        val args = plan.arguments(picked)
        // Only this login's most recent preview may be committed, once. Never retry an uncertain write.
        preview = null
        val value = call(EP_IMPORT, args)
        currentCoroutineContext().ensureActive()
        if (!current() || !canImport) throw DshClosedException()
        return plan.results(picked, value)
    }

    override fun capabilities(): McpHostCapabilities = McpHostCapabilities(
        canListCustom = carrier.allowsEndpoint(EP_WATCH_SERVERS),
        canSave = carrier.allowsEndpoint(EP_SAVE_SERVER),
        canRemove = carrier.allowsEndpoint(EP_REMOVE_SERVER),
        canToggle = carrier.allowsEndpoint(EP_SET_ENABLED),
        canRestartManaged = carrier.allowsEndpoint(EP_RESTART_MANAGED),
    )

    override fun customServers() = carrier.mcpSnapshots(EP_WATCH_SERVERS, current).map { item ->
        item?.let(CustomMcpServerList::fromJson)
    }

    override suspend fun listCustomServers() = customServers().first()

    override suspend fun canEnable(): Boolean {
        val caps = plugins.capabilities()
        return caps.canListBundles && caps.canToggleBundles && capabilities().canListCustom &&
            readWhenReady(current) { plugins.listBundles() }.any { it.name == CONNECTORS && it.availability != "missing" }
    }

    override suspend fun enable(): CustomMcpServerList? {
        listCustomServers()?.let { return it }
        if (!canEnable() || !current()) return null
        if (plugins.setBundleEnabled(CONNECTORS, true).application != PluginApplication.Applied) return null
        repeat(20) {
            delay(300)
            listCustomServers()?.let { return it }
        }
        return null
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

    private suspend fun call(endpoint: String, args: JsonObject): JsonElement? {
        currentCoroutineContext().ensureActive()
        if (!current() || !carrier.allowsEndpoint(endpoint)) throw DshClosedException()
        return when (val res = carrier.call(endpoint, args)) {
            is DshRpcResult.Ok -> res.value
            is DshRpcResult.Error -> throw res.error
        }
    }

    companion object {
        const val CONNECTORS = "@deepseek-ai/dsh-client-ui-connectors"
        const val EP_WATCH_SERVERS = "connectors/watchServers"
        const val EP_SAVE_SERVER = "connectors/saveServer"
        const val EP_REMOVE_SERVER = "connectors/removeServer"
        const val EP_SET_ENABLED = "connectors/setServerEnabled"
        const val EP_RESTART_MANAGED = "mcpManager/restart"
        private const val EP_SCAN = "connectors/scanImports"
        private const val EP_IMPORT = "connectors/importServers"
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
    val canEnable: Boolean = false,
) {
    /** Probe and restart target the saved configuration, never an unsaved form. */
    internal fun acceptsRuntime(name: String): Boolean {
        if (saving || conflict || busyIds.isNotEmpty()) return false
        val edit = page as? McpPageMode.Edit ?: return servers.none { it.name == name }
        val saved = servers.singleOrNull { it.id == edit.editingId && it.name == name } ?: return false
        return saved.enabled && saved.editableDraft == draft
    }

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
        val state = _state.value
        if (cancelled || state.saving || state.busyIds.isNotEmpty()) return
        if (state.page is McpPageMode.Edit) {
            // Keep the unsaved draft until the user returns. Never rebase on a replacement row.
            if (state.conflict) dismissBanner()
            return
        }
        loadJob?.cancel()
        val gen = ++generation
        if (!caps.canListCustom) {
            _state.value = McpSettingsState(capabilities = caps, available = false)
            return
        }
        _state.update { it.copy(capabilities = caps, loading = true, error = null, savedNotice = false) }
        loadJob = scope.launch {
            try {
                gateway.customServers().collect { list ->
                    if (cancelled || gen != generation) return@collect
                    val canEnable = list == null && gateway.canEnable()
                    if (cancelled || gen != generation) return@collect
                    _state.update { before ->
                        if (before.page !is McpPageMode.List || before.saving || before.busyIds.isNotEmpty()) before
                        else before.copy(
                            available = list?.available == true || canEnable,
                            canEnable = canEnable,
                            revision = list?.revision,
                            servers = list?.servers.orEmpty(),
                            loading = false,
                            conflict = false,
                        )
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (_: Exception) {
                if (cancelled || gen != generation) return@launch
                _state.update { it.copy(loading = false, error = "", canEnable = false) }
            }
        }
    }

    fun startAdd() {
        val state = _state.value
        if (cancelled || !state.capabilities.canSave || !state.available || state.loading ||
            state.page != McpPageMode.List || state.busyIds.isNotEmpty()) return
        if (state.revision != null) {
            openForm()
            return
        }
        if (!state.canEnable) return
        val gen = generation
        _state.update { it.copy(loading = true, error = null) }
        scope.launch {
            try {
                val list = gateway.enable()
                if (cancelled || gen != generation) return@launch
                check(list != null && list.available && list.revision != null)
                _state.update { it.copy(loading = false, canEnable = false, revision = list.revision, servers = list.servers) }
                openForm()
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                if (!cancelled && gen == generation) _state.update { it.copy(loading = false, error = "") }
            }
        }
    }

    private fun openForm() {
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
        val state = _state.value
        if (cancelled || !state.capabilities.canSave || state.page != McpPageMode.List || state.loading ||
            state.revision == null || state.busyIds.isNotEmpty() || state.servers.none { it === server }) return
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
        if (cancelled || _state.value.saving || _state.value.page !is McpPageMode.Edit) return
        _state.update {
            it.copy(
                draft = transform(it.draft),
                problems = emptyList(),
                error = null,
            )
        }
    }

    /** An advanced edit may update the row's base only if the ordinary form is still identical. */
    suspend fun refreshAdvanced(server: CustomMcpServer, current: () -> Boolean = { true }) {
        val state = _state.value
        val page = state.page as? McpPageMode.Edit ?: return
        if (cancelled || !current() || page.editingId != server.id || !state.acceptsRuntime(server.name) ||
            state.servers.none { it === server }) return
        val list = gateway.listCustomServers() ?: return
        if (cancelled || !current() || !list.available || list.revision == null) return
        val next = list.servers.singleOrNull { it.id == server.id } ?: return
        if (next.editableDraft != server.editableDraft || next.inherited != server.inherited || !next.enabled) return
        _state.update { old ->
            if (old.page !== page || old.draft != state.draft || old.saving || !current()) old
            else old.copy(servers = list.servers, revision = list.revision)
        }
    }

    fun navigateBack(): Boolean {
        if (_state.value.page is McpPageMode.Edit) {
            if (_state.value.saving) return true
            _state.update {
                it.copy(page = McpPageMode.List, draft = McpServerDraft(""), problems = emptyList(), error = null)
            }
            load()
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

    /** Freeze row identity across the fresh preflight and never replay a mutation after any outcome. */
    private fun change(
        server: CustomMcpServer?,
        editing: Boolean = false,
        write: suspend (String) -> Unit,
        confirmed: (List<CustomMcpServer>) -> Boolean,
    ) {
        val state = _state.value
        if (cancelled || state.loading || state.saving || state.busyIds.isNotEmpty() || state.revision == null ||
            editing != (state.page is McpPageMode.Edit) ||
            (server != null && state.servers.none { it === server })) return
        val gen = generation
        _state.update {
            it.copy(saving = editing, busyIds = if (editing) emptySet() else setOf(checkNotNull(server).id),
                error = null, savedNotice = false, conflict = false)
        }
        scope.launch {
            try {
                val list = gateway.listCustomServers()
                if (cancelled || gen != generation) return@launch
                check(list?.available == true && list.revision != null)
                if (server != null && list.servers.singleOrNull { it.id == server.id } != server) {
                    throw DshRemoteException("connectors/conflict", "Server changed")
                }
                if (editing && server == null && list.servers.any {
                        normalizeMcpKey(it.name) == normalizeMcpKey(state.draft.name)
                    }) throw DshRemoteException("connectors/conflict", "Name taken")
                write(list.revision)
                if (cancelled || gen != generation) return@launch
                val result = gateway.listCustomServers()
                if (cancelled || gen != generation) return@launch
                check(result?.available == true && result.revision != null && confirmed(result.servers))
                _state.update {
                    it.copy(saving = false, busyIds = emptySet(), page = McpPageMode.List,
                        draft = McpServerDraft(name = ""), revision = result.revision, servers = result.servers,
                        savedNotice = editing, error = null)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (failure: Exception) {
                if (cancelled || gen != generation) return@launch
                val conflict = failure is DshRemoteException && failure.code == "connectors/conflict"
                _state.update {
                    it.copy(saving = false, busyIds = emptySet(), conflict = conflict,
                        error = if (conflict) null else "")
                }
            }
        }
    }

    fun saveDraft() {
        val state = _state.value
        val edit = state.page as? McpPageMode.Edit ?: return
        if (!state.capabilities.canSave || !validateCurrent()) return
        val server = edit.editingId?.let { id -> state.servers.singleOrNull { it.id == id } ?: return }
        change(server, editing = true, write = { revision ->
            gateway.saveServer(state.draft, revision, edit.editingId)
        }, confirmed = { rows ->
            rows.any { it.name == state.draft.name.trim() && (server == null || it.id == server.id) }
        })
    }

    fun toggleServer(server: CustomMcpServer, enabled: Boolean) {
        if (!_state.value.capabilities.canToggle || enabled == server.enabled) return
        change(server, write = { gateway.setServerEnabled(server.id, enabled, it) },
            confirmed = { rows -> rows.singleOrNull { it.id == server.id }?.enabled == enabled })
    }

    fun removeServer(server: CustomMcpServer) {
        if (server.inherited || !_state.value.capabilities.canRemove) return
        change(server, write = { gateway.removeServer(server.id, it) },
            confirmed = { rows -> rows.none { it.id == server.id } })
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
