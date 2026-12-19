package io.github.kouzakiumi.dsh_pocket.nativeclient

import java.util.Collections

/**
 * Composite read-only [ChatTranscript.items] snapshot pairing an unmodifiable
 * durable prefix with the current streaming draft tail without copying the
 * prefix on every chunk.
 */
internal class LiveChatItems internal constructor(
    private val durable: List<ChatItem>,
    drafts: List<ChatItem>,
) : AbstractList<ChatItem>(), RandomAccess {
    private val drafts: List<ChatItem> = Collections.unmodifiableList(drafts)

    /** Number of durable items before the live draft tail. */
    val durableLength: Int
        get() = durable.size

    /** Whether [other] shares the exact same durable prefix list instance. */
    fun sharesDurablePrefix(other: LiveChatItems): Boolean = durable === other.durable

    override val size: Int
        get() = durable.size + drafts.size

    override fun get(index: Int): ChatItem {
        val cut = durable.size
        val total = cut + drafts.size
        if (index < 0 || index >= total) {
            throw IndexOutOfBoundsException("Index $index out of bounds for size $total")
        }
        return if (index < cut) durable[index] else drafts[index - cut]
    }
}
