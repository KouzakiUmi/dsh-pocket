package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

private fun engineName(key: String) = key.replace(Regex("([a-z0-9])([A-Z])"), "$1 $2")
    .replace('-', ' ').replace('_', ' ').replaceFirstChar { it.uppercase() }

internal fun L10n.enginePageTitle(key: String, title: String? = null) = when (key) {
    "general" -> engineGeneralTitle
    "web" -> engineSearchTitle
    "subagent" -> engineSubagentTitle
    "agent-loop" -> engineAgentLoopTitle
    "shell" -> engineShellTitle
    "cot-translation" -> engineThinkingTranslationTitle
    "plugin-market" -> enginePluginIndexesTitle
    "session-log-deepseek" -> engineGeneralData
    "ui-settings", "ui-chat" -> engineGeneralWebDisplay
    "ui-conversation" -> engineGeneralWebSending
    "system-prompt" -> enginePersonaTitle
    "action-cards" -> engineActionCards
    MESSAGES_SEARCH, API_SEARCH -> engineSearchDeepSeek
    SUBAGENT_MODELS -> engineSubagentModelsTitle
    else -> title ?: engineName(key)
}

internal fun L10n.fieldTitle(ns: String, field: EngineField): String {
    val key = field.name
    return when ("$ns.$key") {
        "subagent.maxDepth" -> engineSubagentMaxDepth
        "subagent.maxActiveSubagents" -> engineSubagentMaxActive
        "agent-loop.maxParallelToolCalls" -> engineAgentMaxParallelCalls
        "system-prompt.personaPrefix" -> enginePersonaPrefix
        "system-prompt.personaSuffix" -> enginePersonaSuffix
        "action-cards.enabled" -> engineActionCards
        "session-log-deepseek.enabled" -> engineChatLogUpload
        "ui-settings.enabled" -> engineGeneralShowCodingView
        "ui-chat.transcriptView" -> engineGeneralWorkDetails
        "ui-chat.collapseTiming" -> engineGeneralCollapseTiming
        "ui-chat.performanceUsage" -> engineGeneralPerformanceUsage
        "ui-chat.linkOpening" -> engineGeneralLinkOpening
        "ui-chat.foldedReplies" -> engineGeneralFoldedReplies
        "ui-conversation.busyEnter" -> engineGeneralBusySend
        "ui-conversation.maxConcurrentFileUploads" -> engineGeneralParallelUploads
        "$MESSAGES_SEARCH.maxUses" -> engineSearchMaxUses
        "$MESSAGES_SEARCH.model" -> engineSearchHelperModel
        "$API_SEARCH.count" -> engineSearchResultsPerSearch
        "$API_SEARCH.sendOriginalQuestion" -> engineSearchSendOriginalQuestion
        "cot-translation.provider" -> engineTranslationProvider
        "cot-translation.targetLanguage" -> engineTranslationTargetLanguage
        "plugin-market.indexes" -> enginePluginIndexSources
        else -> field.spec.title ?: when (key) {
            "timeoutMs" -> engineFieldCommandTimeout
            "maxOutputBytes" -> engineFieldMaxOutput
            "maxTimeoutMs" -> engineFieldMaxTimeout
            "maxSpillBytes" -> engineFieldMaxSpill
            "graceMs" -> engineFieldGracePeriod
            "cwd" -> engineFieldDefaultCwd
            "apiKey" -> "API Key"
            "baseURL" -> engineFieldBaseUrl
            "maxTokens" -> engineFieldMaxTokens
            "apiVersion" -> engineFieldApiVersion
            "enabled" -> engineFieldEnabled
            "command" -> engineFieldCommand
            "model" -> engineModelTitle
            "provider" -> engineProviderTitle
            "path" -> engineFieldPath
            "systemPrompt" -> engineFieldSystemPrompt
            "temperature" -> engineFieldTemperature
            else -> field.spec.help?.takeIf { it.length < 44 && '\n' !in it } ?: engineName(key)
        }
    }
}

internal fun L10n.engineOption(value: JsonElement): String {
    val label = (value as? JsonPrimitive)?.content ?: return value.toString()
    return when (label) {
        "compact" -> engineFieldCompact
        "standard" -> engineFieldStandard
        "detailed", "expanded", "normal" -> engineFieldDetailed
        "verbose" -> engineFieldVerbose
        "completion" -> engineGeneralOnCompletion
        "next-input" -> engineGeneralOnNewMessage
        "sidebar" -> engineGeneralAppSidebar
        "new-tab" -> engineGeneralDefaultBrowser
        "all" -> engineGeneralFoldedAll
        "final" -> engineGeneralFoldedFinal
        "queue" -> engineGeneralQueueSend
        "steer" -> engineGeneralSteerSend
        "auto" -> engineFieldAuto
        "deepseek-account" -> engineTranslationAccountPaid
        "deepseek-official" -> engineTranslationApiPaid
        else -> label
    }
}

internal fun L10n.engineUnit(unit: EngineUnit) = when (unit) {
    EngineUnit.Milliseconds, EngineUnit.Seconds -> engineFieldSecondsUnit
    EngineUnit.Bytes -> engineFieldBytesUnit
    EngineUnit.Percentage -> "%"
    EngineUnit.None -> ""
}

internal fun L10n.engineValue(field: EngineField, value: JsonElement? = field.value): String = when {
    field.secret -> ""
    field.spec.kind == EngineKind.Unsupported -> engineFieldEditOnWeb
    value == null -> commonNotSet
    value is JsonArray -> engineFieldItemCount(value.size.toLong())
    value is JsonObject -> engineFieldItemCount(value.size.toLong())
    value is JsonNull -> "null"
    field.spec.kind == EngineKind.Flags -> {
        val number = (value as? JsonPrimitive)?.intOrNull ?: 0
        field.spec.bits.filterValues { it and number != 0 }.keys.joinToString(" · ").ifEmpty { engineFieldNone }
    }
    field.spec.kind == EngineKind.Choice -> engineOption(value)
    field.spec.kind == EngineKind.Switch -> if (value == JsonPrimitive(true)) engineFieldOn else engineFieldOff
    field.spec.kind == EngineKind.Number -> listOf(
        field.spec.input(value, field.name), engineUnit(field.spec.unit(field.name)),
    ).filter { it.isNotEmpty() }.joinToString(" ")
    else -> field.spec.input(value, field.name).take(120).ifBlank { commonNotSet }
}

internal fun L10n.engineProblem(issue: EngineIssue) = when (issue) {
    EngineIssue.Read, EngineIssue.Malformed -> engineSettingsReadFailed
    EngineIssue.Models -> engineSubagentReadModelsFailed
    EngineIssue.Unsupported -> engineSettingsVersionRequired
    EngineIssue.ReadOnly -> engineSettingsReadOnly
    EngineIssue.Locked -> engineFieldLocked
    EngineIssue.Host -> engineSettingsHostChanged
    EngineIssue.Target -> engineSecretTargetChanged
    EngineIssue.Conflict -> stateSettingsRefreshed
    EngineIssue.Rejected -> stateSettingsRejected
    EngineIssue.Unconfirmed -> commonSaveFailedRetry
    EngineIssue.Invalid -> stateSettingsInvalidValue
    EngineIssue.KeepModel -> engineSubagentKeepOneModel
    EngineIssue.UnavailableModel -> engineNewChatDefaultsSelectionUnavailable
    EngineIssue.Environment -> stateCredentialFromEnvironment
}
