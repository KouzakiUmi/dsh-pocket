package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.SecretStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import java.math.BigDecimal
import java.net.URI
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*

/** The same endpoint, reference, header and key binding is checked when restoring a saved key. */
fun providerKeyRecord(binding: ProviderKeyBinding): JsonObject {
    fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    val base = URI(binding.baseUrl.trimEnd('/'))
    val suffix = binding.protocol.suffix
    val endpoint = when {
        base.rawPath.endsWith(suffix) -> base.toString()
        binding.protocol == ProviderProtocol.Anthropic && base.rawPath.endsWith("/v1") -> "$base/messages"
        else -> "$base$suffix"
    }
    val headers = binding.headers.mapKeys { it.key.lowercase() }.toSortedMap()
    return buildJsonObject {
        put("endpoint", endpoint)
        put("api", binding.protocol.id)
        put("keyRef", binding.ref)
        put("digest", digest(binding.key))
        put("headersDigest", digest(JsonObject(headers.mapValues { JsonPrimitive(it.value) }).toString()))
    }
}

/** Same encrypted names and destination binding as provider_keys.dart and phone_operator_config.dart. */
internal class DeviceProviderKeys(private val store: SecretStore) : ProviderLocalKeys {
    override suspend fun save(binding: ProviderKeyBinding) {
        val record = providerKeyRecord(binding)
        currentCoroutineContext().ensureActive()
        store.write("phone_operator_binding_${binding.route}", record.toString())
        currentCoroutineContext().ensureActive()
        store.write("provider_key_${binding.route}", binding.key)
    }

    override suspend fun remove(route: String) {
        currentCoroutineContext().ensureActive()
        store.delete("provider_key_$route")
        currentCoroutineContext().ensureActive()
        store.delete("phone_operator_binding_$route")
    }

    override suspend fun deepSeek(key: String?) {
        currentCoroutineContext().ensureActive()
        if (key == null) store.delete("deepseek_api_key") else store.write("deepseek_api_key", key)
    }
}

internal fun providerTokenCount(value: String): Int? {
    if (value.isBlank()) return null
    val text = value.filterNot { it.isWhitespace() || it == ',' || it == '_' }
    val parts = Regex("""(\d+(?:\.\d+)?)([kKmM]?)""").matchEntire(text)?.groupValues
        ?: throw ProviderFailure(ProviderIssue.InvalidTokens)
    val power = when (parts[2].lowercase()) {
        "k" -> 3
        "m" -> 6
        else -> 0
    }
    return runCatching { BigDecimal(parts[1]).movePointRight(power).intValueExact() }
        .getOrNull()?.takeIf { it > 0 } ?: throw ProviderFailure(ProviderIssue.InvalidTokens)
}

internal fun ModelInfo.asProviderSelection(): ModelSelection {
    val ids = efforts.map { it.id }
    val initial = defaultEffort?.takeIf { it in ids } ?: "medium".takeIf { it in ids }
        ?: ids.firstOrNull { it != "off" && it != "none" } ?: ids.firstOrNull()
    return ModelSelection(provider, id, initial)
}

internal enum class ProviderPage { List, Detail, Editor, Candidates, Defaults, Subscription }
internal enum class ProviderTask { Load, Test, Discover, Save, Delete, Defaults, Key, Subscription }

internal data class ProviderState(
    val page: ProviderPage = ProviderPage.List,
    val snapshot: ProviderSnapshot? = null,
    val route: String? = null,
    val account: ProviderSubscription? = null,
    val draft: ProviderDraft? = null,
    val candidates: List<ProviderModel> = emptyList(),
    val task: ProviderTask? = null,
    val issue: ProviderIssue? = null,
    val tested: Int? = null,
    val saved: Boolean = false,
    val completedUrl: String? = null,
) {
    val current get() = snapshot?.profile(route)
    val busy get() = task != null
    val dirty get() = draft != null && draft != (current?.draft() ?: ProviderDraft())
    override fun toString() = "ProviderState(page=$page, task=$task, issue=$issue)"
}

/**
 * All UI events are delivered on the owning composition's main scope. A host change disposes
 * this controller even when the replacement happens to have the same logical host id.
 */
internal class ProviderController(
    private val api: ProviderApi, private val scope: CoroutineScope, private val changed: () -> Unit = {},
) {
    private val mutable = MutableStateFlow(ProviderState())
    val state = mutable.asStateFlow()
    val subscriptions get() = api.subscriptions
    private var closed = false
    private var operation: Job? = null

    fun close() {
        closed = true
        operation?.cancel()
        mutable.value = ProviderState()
    }

    private fun edit(transform: (ProviderState) -> ProviderState) {
        if (closed || state.value.busy) return
        mutable.value = transform(state.value.copy(issue = null, tested = null, saved = false))
    }

    private fun run(task: ProviderTask, request: suspend (ProviderState) -> ProviderState) {
        val previous = state.value
        if (closed || previous.busy) return
        val start = previous.copy(task = task, issue = null, saved = false, tested = null)
        mutable.value = start
        operation = scope.launch {
            val result = try {
                request(start)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val problem = (error as? ProviderFailure)?.issue ?: ProviderIssue.Failed
                val savedRoute = (error as? ProviderFailure)?.savedRoute
                if (savedRoute != null || task == ProviderTask.Delete || task == ProviderTask.Key ||
                    task == ProviderTask.Defaults || task == ProviderTask.Subscription || problem == ProviderIssue.Conflict) {
                    // After a partial write drop the draft. Retrying a missing key opens the saved route.
                    reload(savedRoute ?: previous.route).copy(issue = problem)
                } else start.copy(issue = problem)
            }
            currentCoroutineContext().ensureActive()
            if (!closed) {
                mutable.value = result.copy(task = null)
                if (result.saved && task != ProviderTask.Load && task != ProviderTask.Test &&
                    task != ProviderTask.Discover) changed()
            }
        }
    }

    private suspend fun reload(route: String? = null): ProviderState {
        val snapshot = try {
            api.load { !closed }
        } catch (failure: ProviderFailure) {
            return ProviderState(issue = failure.issue)
        }
        val active = snapshot.profile(route)
        return ProviderState(
            snapshot = snapshot, route = active?.id,
            page = if (active == null) ProviderPage.List else ProviderPage.Detail,
        )
    }

    fun load() = run(ProviderTask.Load) { reload(it.route) }
    fun subscription(account: ProviderSubscription) = edit {
        if (it.snapshot?.subscriptions?.contains(account) == true) it.copy(
            page = ProviderPage.Subscription, account = account,
        ) else it
    }

    fun signOut() = run(ProviderTask.Subscription) {
        subscriptions.signOut(it.account ?: return@run it)
        reload().confirmed()
    }

    fun signedIn() = run(ProviderTask.Subscription) { previous ->
        val refreshed = reload()
        val current = refreshed.snapshot?.subscriptions?.singleOrNull { it.id == previous.account?.id }
        if (current?.signedIn == true && !current.signOutPending) refreshed.confirmed()
        else refreshed.copy(issue = ProviderIssue.ConfirmFailed)
    }

    fun updateContext(modelId: String, tokens: Int?) = run(ProviderTask.Subscription) { previous ->
        val account = previous.account ?: return@run previous
        api.saveContext(previous.snapshot!!, account, modelId, tokens)
        val refreshed = reload()
        val current = refreshed.snapshot?.subscriptions?.singleOrNull { it.id == account.id }
        if (current == null) refreshed else refreshed.copy(page = ProviderPage.Subscription, account = current).confirmed()
    }

    fun open(id: String) = edit {
        if (it.snapshot?.profile(id) != null) it.copy(page = ProviderPage.Detail, route = id) else it
    }

    fun editor() = edit {
        val item = it.current
        if (it.snapshot?.writable != true || item?.editable == false) it
        else it.copy(page = ProviderPage.Editor, draft = item?.draft() ?: ProviderDraft())
    }

    fun update(draft: ProviderDraft) = edit {
        if (it.page == ProviderPage.Editor) it.copy(draft = draft, completedUrl = it.completedUrl?.takeIf { url ->
            url == draft.baseUrl
        }) else it
    }

    fun defaults() = edit {
        if (it.snapshot?.defaults?.writable == true && !it.snapshot?.catalog.isNullOrEmpty())
            it.copy(page = ProviderPage.Defaults) else it
    }

    fun back() {
        if (state.value.task == ProviderTask.Discover || state.value.task == ProviderTask.Test) {
            operation?.cancel()
            mutable.value = state.value.copy(task = null)
            return
        }
        edit {
            when (it.page) {
                ProviderPage.Candidates -> it.copy(page = ProviderPage.Editor, candidates = emptyList())
                ProviderPage.Editor -> it.copy(page = if (it.route == null) ProviderPage.List else ProviderPage.Detail,
                    draft = null, completedUrl = null)
                else -> ProviderState(snapshot = it.snapshot)
            }
        }
    }

    fun test() = run(ProviderTask.Test) {
        val profile = it.current ?: return@run it
        it.copy(tested = api.discover(it.snapshot!!, it.route, profile.draft()).models.size)
    }

    fun discover() = run(ProviderTask.Discover) {
        val draft = it.draft ?: return@run it
        val found = api.discover(it.snapshot!!, it.route, draft)
        it.copy(page = ProviderPage.Candidates, candidates = found.models,
            draft = draft.copy(baseUrl = found.baseUrl),
            completedUrl = found.baseUrl.takeIf { url -> !draft.baseUrl.trim().startsWith(url) })
    }

    fun adopt(ids: Set<String>) = edit { current ->
        val draft = current.draft ?: return@edit current
        val models = (draft.models + current.candidates.filter { it.id in ids }).distinctBy { it.id }
        current.copy(page = ProviderPage.Editor, draft = draft.copy(models = models), candidates = emptyList())
    }

    private fun ProviderState.confirmed() = copy(saved = issue == null)

    fun save() = run(ProviderTask.Save) {
        val route = api.save(it.snapshot!!, it.route, it.draft ?: return@run it)
        reload(route).confirmed()
    }

    fun saveModel(model: ProviderModel) = run(ProviderTask.Save) {
        val profile = it.current ?: return@run it
        val draft = profile.draft().copy(models = profile.models.map { previous ->
            if (previous.id == model.id) model else previous
        })
        reload(api.save(it.snapshot!!, profile.id, draft)).confirmed()
    }

    fun remove() = run(ProviderTask.Delete) {
        api.remove(it.snapshot!!, it.route ?: return@run it)
        reload().confirmed()
    }

    fun deepSeek(key: String?) = run(ProviderTask.Key) {
        api.deepSeek(it.snapshot!!, key)
        reload().confirmed()
    }

    fun saveDefault(selection: ModelSelection, remember: Boolean?) = run(ProviderTask.Defaults) {
        api.saveDefault(it.snapshot!!, selection, remember)
        reload().confirmed()
    }
}
