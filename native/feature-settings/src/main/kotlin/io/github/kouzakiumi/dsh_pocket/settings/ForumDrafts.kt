package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import java.security.MessageDigest
import java.util.Base64

internal data class ForumTextDraft(val title: String, val body: String, val category: Long?)

/** Like the original composer, keep drafts only in memory. The same topic number
 * on another site or under another login must never reopen these words. */
internal class ForumDraftBook {
    private val entries = mutableMapOf<Pair<String, Long?>, ForumTextDraft>()

    private fun owner(api: ForumApi): String {
        val grant = checkNotNull(api.grant)
        val bytes = (api.base + "\u0000" + grant.client + "\u0000" + grant.key).toByteArray()
        return try {
            Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(bytes))
        } finally { bytes.fill(0) }
    }

    fun saved(api: ForumApi, topic: Long?) = if (api.signedIn) entries[owner(api) to topic] else null

    fun save(api: ForumApi, topic: Long?, value: ForumTextDraft) {
        if (!api.signedIn) return
        val key = owner(api) to topic
        if (value.title.isBlank() && value.body.isBlank() && value.category == null) entries.remove(key)
        else entries[key] = value
    }

    fun clearSent(api: ForumApi, topic: Long?, sent: ForumTextDraft?) {
        if (sent != null && api.signedIn) entries.remove(owner(api) to topic, sent)
    }

    fun retire(api: ForumApi) {
        if (!api.signedIn) return
        val key = owner(api)
        entries.keys.removeAll { it.first == key }
    }
}

internal val forumDrafts = ForumDraftBook()

internal fun TextFieldValue.insertForumBlock(markdown: String): TextFieldValue {
    val before = text.take(selection.min)
    val after = text.drop(selection.max)
    val lead = if (before.isEmpty() || before.endsWith('\n')) "" else "\n"
    val trail = if (after.startsWith('\n')) "" else "\n"
    val block = lead + markdown + trail
    return TextFieldValue(before + block + after, TextRange(before.length + block.length))
}
