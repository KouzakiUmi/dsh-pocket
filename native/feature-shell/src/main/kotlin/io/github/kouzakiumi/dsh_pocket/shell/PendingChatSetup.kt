package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.nativeclient.ModelSelection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

/** new_chat_modes.dart. The host must confirm each pick before the first prompt. */
internal data class PendingChatSetup(
    val preset: String? = null,
    val permission: String? = null,
    val model: ModelSelection? = null,
) {
    val empty get() = preset == null && permission == null && model == null

    fun encode() = buildJsonObject {
        preset?.let { put("preset", it) }
        permission?.let { put("permission", it) }
        model?.let { choice ->
            putJsonObject("model") {
                put("provider", choice.provider)
                put("model", choice.model)
                choice.reasoningEffort?.let { put("reasoningEffort", it) }
            }
        }
    }

    companion object {
        fun decode(raw: JsonElement?): PendingChatSetup {
            if (raw == null) return PendingChatSetup()
            fun JsonObject.field(name: String): String? = get(name)?.takeUnless { it == JsonNull }?.let {
                require(it is JsonPrimitive && it.isString && it.content.isNotBlank() && it.content.none(Char::isISOControl))
                it.content
            }
            val obj = raw.jsonObject
            return PendingChatSetup(obj.field("preset"), obj.field("permission"),
                obj["model"]?.takeUnless { it == JsonNull }?.jsonObject?.let {
                    ModelSelection(requireNotNull(it.field("provider")), requireNotNull(it.field("model")), it.field("reasoningEffort"))
                })
        }
    }
}

/**
 * One instance per login. A manual login without a verified profile has only transient picks.
 * Merge each write with the latest shared map while holding the same lock as draft migration.
 */
internal class PendingChatSetups private constructor(
    private val store: PrefsStore?,
    private val kind: String,
    private val profile: String,
    private var values: Map<String, JsonElement>,
) {
    constructor() : this(null, "", "", emptyMap())

    companion object {
        private const val PREF = "new_chat_owed_setup_v1"
        private const val LIMIT = 20

        private fun read(store: PrefsStore): Map<String, JsonElement> =
            store.string(PREF)?.let { Json.parseToJsonElement(it).jsonObject }.orEmpty()

        fun load(store: PrefsStore, kind: String, profile: String) =
            PendingChatSetups(store, kind, profile, runCatching { read(store) }.getOrDefault(emptyMap()))
    }

    private fun key(id: String) = buildJsonArray { add(kind); add(profile); add(id) }.toString()
    fun contains(id: String) = key(id) in values
    fun get(id: String) = PendingChatSetup.decode(values[key(id)])

    suspend fun retireModel(id: String, current: () -> Boolean) {
        if (!current()) return
        val owed = get(id)
        if (owed.model != null) put(id, owed.copy(model = null)) { current() && get(id) == owed }
    }

    suspend fun put(id: String, next: PendingChatSetup, current: () -> Boolean = { true }) {
        val key = key(id)
        viewPrefsLock.withLock {
            if (!current()) return
            val old = values[key]
            val records = withContext(NonCancellable + Dispatchers.IO) {
                val all = (if (store == null) values else read(store)).toMutableMap()
                check(all.remove(key) == old)
                if (!next.empty) all[key] = next.encode()
                while (all.size > LIMIT) all.remove(all.keys.first())
                if (store != null) {
                    val saved = if (all.isEmpty()) store.remove(PREF) else store.putString(PREF, JsonObject(all).toString())
                    check(saved && read(store) == all)
                }
                all
            }
            values = records
        }
    }

    /** A changed setup, owner or failed action must leave the unsent text alone. */
    suspend fun settle(
        id: String, current: () -> Boolean,
        preset: suspend (String) -> Unit,
        permission: suspend (String) -> Unit,
        model: suspend (ModelSelection) -> Unit,
    ) {
        var owed = get(id)
        suspend fun confirmed(next: PendingChatSetup) {
            check(current() && get(id) == owed)
            put(id, next)
            owed = next
            check(current())
        }
        check(current())
        owed.preset?.let { preset(it); confirmed(owed.copy(preset = null)) }
        owed.permission?.let { permission(it); confirmed(owed.copy(permission = null)) }
        owed.model?.let { model(it); confirmed(owed.copy(model = null)) }
        check(!contains(id))
    }
}
