package io.github.kouzakiumi.dsh_pocket.settings

/** Matches the Android channel form. A preset is the complete set of addresses, never just its name. */
internal data class ChannelPreset(
    val id: String,
    val name: String,
    val endpoints: Map<String, String>,
    val piProvider: String?,
    val models: List<String> = emptyList(),
)

internal val channelPresets = listOf(
    ChannelPreset("deepseek", "DeepSeek", mapOf(
        "anthropic" to "https://api.deepseek.com/anthropic", "openai" to "https://api.deepseek.com",
    ), "deepseek", listOf("deepseek-flash[1m]")),
    ChannelPreset("anthropic", "Anthropic", mapOf("anthropic" to "https://api.anthropic.com"), "anthropic"),
    ChannelPreset("openai", "OpenAI", mapOf(
        "responses" to "https://api.openai.com/v1", "openai" to "https://api.openai.com/v1",
    ), "openai"),
    ChannelPreset("gemini", "Gemini", mapOf("gemini" to ""), "google"),
    ChannelPreset("openrouter", "OpenRouter", mapOf("openai" to "https://openrouter.ai/api/v1"), "openrouter"),
    ChannelPreset("kimi", "Kimi", mapOf(
        "anthropic" to "https://api.moonshot.cn/anthropic", "openai" to "https://api.moonshot.cn/v1",
    ), "moonshotai-cn", listOf("kimi-k3[1m]")),
    ChannelPreset("zhipu", "智谱 GLM", mapOf("anthropic" to "https://open.bigmodel.cn/api/anthropic"),
        "zai-coding-cn", listOf("glm-5.4[1m]")),
    ChannelPreset("siliconflow", "硅基流动", mapOf("openai" to "https://api.siliconflow.cn/v1"), null),
)

internal fun channelPreset(endpoints: Map<String, String>): ChannelPreset? =
    channelPresets.firstOrNull { it.endpoints == endpoints }

internal val channelSlots = listOf("default", "opus", "sonnet", "haiku", "fast", "subagent")
internal const val CHANNEL_FALLBACK_LIMIT = 2

internal data class ChannelMapping(
    val slots: Map<String, String> = emptyMap(),
    val reasoning: List<String> = emptyList(),
    val fallbacks: List<String> = emptyList(),
    val piProvider: String? = null,
) {
    fun forSave(old: ChannelSummary?, endpoints: Map<String, String>, models: List<String>): ChannelMapping {
        val prior = old?.mapping
        // Hosts can have more than the two editor choices. Allow retaining or reducing an existing list.
        require(fallbacks.size <= CHANNEL_FALLBACK_LIMIT || fallbacks.all { it in prior?.fallbacks.orEmpty() })
        require(fallbacks.all { it.isNotBlank() && it != old?.id })
        require(fallbacks.distinct().size == fallbacks.size)
        // The Host replaces the whole row. Keep any slots a newer Host knows and this editor does not.
        val preserved = prior?.slots.orEmpty().filterKeys { it !in channelSlots }
        val edited = slots.filterKeys { it in channelSlots }.mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
        return copy(
            slots = preserved + edited,
            reasoning = models.filter { it in reasoning },
            piProvider = if (old?.endpoints == endpoints) prior?.piProvider else channelPreset(endpoints)?.piProvider,
        )
    }
}
