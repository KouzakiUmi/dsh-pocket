package io.github.kouzakiumi.dsh_pocket.nativeclient

/**
 * Reduces compact snapshot and live text runs received over Flutter's
 * `StandardMessageCodec` into one merged delta map per block, ordered by
 * ascending block index. Reuses [DraftBlock] from
 * [ChatTranscript] while enforcing strict type, key and size limits.
 */
object NativeDraftReplay {
    internal const val MAX_RECORDS = 4096
    internal const val MAX_CHUNKS = 16384
    internal const val MAX_UTF16 = 256_000
    internal const val MAX_BLOCKS = 128

    fun reduce(records: List<*>): List<Map<String, Any>>? {
        if (records.isEmpty() || records.size > MAX_RECORDS) return null
        val blocks = sortedMapOf<Int, DraftBlock>()
        var totalChunks = 0
        var totalUtf16 = 0
        for (raw in records) {
            val map = raw as? Map<*, *> ?: return null
            if (map.size != 3) return null
            val type = map["type"] as? String ?: return null
            val blockType = when (type) {
                "text-chunks" -> "text"
                "reasoning-chunks" -> "reasoning"
                else -> return null
            }
            val index = map["index"] as? Int ?: return null
            if (index < 0) return null
            val texts = map["texts"] as? List<*> ?: return null
            if (texts.isEmpty() || texts.size > MAX_CHUNKS - totalChunks) return null
            // One block lookup per run, including a live burst. Do not allocate
            // a StreamChunk or search the tree for each individual fragment.
            val block = blocks.getOrPut(index) {
                if (blocks.size >= MAX_BLOCKS) return null
                DraftBlock(blockType)
            }
            if (block.type != blockType) return null
            totalChunks += texts.size
            for (part in texts) {
                val text = part as? String ?: return null
                if (text.length > MAX_UTF16 - totalUtf16) return null
                totalUtf16 += text.length
                block.text.append(text)
            }
        }
        val out = ArrayList<Map<String, Any>>(blocks.size)
        for ((index, block) in blocks) {
            val deltaType = if (block.type == "text") "text-delta" else "reasoning-delta"
            out.add(
                mapOf(
                    "type" to deltaType,
                    "index" to index,
                    "text" to block.text.toString(),
                ),
            )
        }
        return out
    }
}
