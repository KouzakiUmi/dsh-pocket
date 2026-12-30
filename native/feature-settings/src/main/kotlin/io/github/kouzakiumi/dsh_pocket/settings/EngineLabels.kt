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

internal val L10n.stopRemoteLogUpload: String get() = when (locale) {
    L10nLocale.Zh -> "停止向 DeepSeek 上传远程会话日志"
    L10nLocale.En -> "Stop uploading remote chat logs to DeepSeek"
    L10nLocale.Ja -> "リモートのチャットログを DeepSeek に送信しない"
    L10nLocale.Ko -> "DeepSeek로 원격 대화 로그 전송 중지"
    L10nLocale.Ru -> "Остановить отправку журналов удалённых чатов в DeepSeek"
    L10nLocale.Es -> "Dejar de enviar registros de chats remotos a DeepSeek"
}

internal val L10n.titleProviderNotice: String get() = when (locale) {
    L10nLocale.Zh -> "标题请求可能会发送给其他提供商。"
    L10nLocale.En -> "Another provider may receive title requests."
    L10nLocale.Ja -> "タイトル生成の依頼が別のプロバイダーに送られる場合があります。"
    L10nLocale.Ko -> "제목 요청이 다른 제공업체로 전송될 수 있어요."
    L10nLocale.Ru -> "Запросы на создание заголовков могут передаваться другому провайдеру."
    L10nLocale.Es -> "Otro proveedor podría recibir solicitudes de títulos."
}

internal fun L10n.enginePageTitle(key: String, title: String? = null) = when (key) {
    "general" -> engineGeneralTitle
    "web" -> engineSearchTitle
    "subagent" -> engineSubagentTitle
    "agent-loop" -> engineAgentLoopTitle
    "shell" -> engineShellTitle
    "cot-translation" -> engineThinkingTranslationTitle
    "plugin-market" -> enginePluginIndexesTitle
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
