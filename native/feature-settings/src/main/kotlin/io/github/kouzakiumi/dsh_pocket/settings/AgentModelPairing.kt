package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import io.github.kouzakiumi.dsh_pocket.chat.AgentChatDefaults
import io.github.kouzakiumi.dsh_pocket.chat.agyOrchestratorChoices
import io.github.kouzakiumi.dsh_pocket.chat.isAgyOrchestrator
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentBackendInfo
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgentOption
import io.github.kouzakiumi.dsh_pocket.core.protocol.AgyModelCatalog

private val fusion = Regex("""(?:^|[^a-z0-9])fusion(?:$|[^a-z0-9])""", RegexOption.IGNORE_CASE)
private val versionNumber = Regex("""\b[vV]?(\d+)\.(\d+)\.(\d+)\b""")

internal fun AgentBackendInfo.beforeFusion(): Boolean {
    if (id != "acp:devin") return false
    val fields = versionNumber.find(version.orEmpty())?.groupValues ?: return false
    val major = fields[1].toIntOrNull() ?: return false
    val minor = fields[2].toIntOrNull() ?: return false
    val patch = fields[3].toIntOrNull() ?: return false
    return major < 3000 || (major == 3000 && (minor < 10 || minor == 10 && patch < 20))
}

internal fun AgentOption.isPair(backend: String): Boolean = when (backend) {
    "acp:devin" -> fusion.containsMatchIn(id) || fusion.containsMatchIn(label)
    "acp:agy" -> isAgyOrchestrator(id, label)
    else -> false
}

internal fun AgyModelCatalog?.offersOrchestrator() =
    this?.models?.any { isAgyOrchestrator(it.id, it.label) } == true

/** A Fusion pair is an opaque model offered by ACP. Do not build IDs from
 * independent lead/sidekick models, nor assume a catalog grants plan access. */
internal fun modelPreferences(
    backend: AgentBackendInfo, defaults: AgentChatDefaults, catalog: AgyModelCatalog?,
    signInMissing: Boolean = backend.signInMissing, allowOrdinaryCatalogModels: Boolean = true,
): List<AgentOption> {
    val agy = backend.id == "acp:agy"
    val directory = if (agy) catalog?.models.orEmpty().map { AgentOption(it.id, it.label) } else emptyList()
    val pairs = directory.filter { it.isPair(backend.id) }.associateBy { it.id }
    val canPair = !signInMissing && !backend.beforeFusion() && (!agy || pairs.isNotEmpty())
    // Only official routes use ordinary catalog models. A pair can be advertised
    // by label alone, even when ACP lists the same ID under a generic name.
    val offered = if (defaults.models.isEmpty() && allowOrdinaryCatalogModels) directory else defaults.models + pairs.values
    return offered.mapNotNull { option ->
        val pair = if (option.isPair(backend.id)) option else pairs[option.id]
        if (pair == null) option else pair.takeIf { canPair }
    }.distinctBy { it.id }
}

internal fun agyRoleSelection(options: List<AgentOption>, saved: String): AgentOption? =
    options.firstOrNull { it.id.equals(saved.trim(), true) || it.label.equals(saved.trim(), true) }

private fun pairingHint(s: L10n, agy: Boolean): String = if (agy) when (s.locale) {
    L10nLocale.Zh -> "角色保存在主机的 AGY 设置中。选择 Orchestrator 后生效，每个角色单独选择推理强度。也可在 agy 中输入 /model。"
    L10nLocale.En -> "Roles are saved in AGY on this host. Select Orchestrator to use them, with effort set per role. You can also use /model in agy."
    L10nLocale.Ja -> "役割はホストの AGY に保存されます。Orchestrator を選択すると各役割の推論強度が適用されます。agy の /model でも設定できます。"
    L10nLocale.Ko -> "호스트의 AGY에 역할이 저장됩니다. Orchestrator를 선택하고 역할별 추론 강도를 지정하세요. agy에서 /model로도 설정할 수 있습니다."
    L10nLocale.Ru -> "Роли сохраняются в AGY на хосте. Выберите Orchestrator и настройте усилие для каждой роли. В agy доступна команда /model."
    L10nLocale.Es -> "Los roles se guardan en AGY en este host. Elige Orchestrator para usarlos y ajusta el esfuerzo por rol. También puedes usar /model en agy."
} else when (s.locale) {
    L10nLocale.Zh -> "需 Devin CLI 3000.10.20 以上及符合条件的付费套餐。在 devin 终端输入 /fusion，选择主模型、推理强度和辅助模型。"
    L10nLocale.En -> "Requires Devin CLI 3000.10.20+ and an eligible paid plan. Use /fusion in the devin terminal to choose the lead, effort and sidekick."
    L10nLocale.Ja -> "Devin CLI 3000.10.20 以降と対象の有料プランが必要です。devin の端末で /fusion を入力して主モデル、推論強度、補助モデルを選択します。"
    L10nLocale.Ko -> "Devin CLI 3000.10.20 이상 및 지원 유료 요금제가 필요합니다. devin 터미널에서 /fusion으로 주 모델, 추론 강도와 보조 모델을 선택하세요."
    L10nLocale.Ru -> "Нужны Devin CLI 3000.10.20+ и подходящий платный тариф. Введите /fusion в терминале devin для выбора ведущей модели, усилия и помощника."
    L10nLocale.Es -> "Requiere Devin CLI 3000.10.20+ y un plan de pago compatible. Usa /fusion en el terminal de devin para elegir modelo principal, esfuerzo y asistente."
}

private fun noPairHint(s: L10n) = when (s.locale) {
    L10nLocale.Zh -> "未收到可选组合。请先在此主机新建会话，或在 CLI 中检查套餐和模型权限。"
    L10nLocale.En -> "No pairings reported. Start a session on this host or check plan and model access in the CLI."
    L10nLocale.Ja -> "選択できる組がありません。このホストで会話を開始するか、CLI でプランと権限を確認してください。"
    L10nLocale.Ko -> "사용 가능한 조합이 없습니다. 호스트에서 새 대화를 시작하거나 CLI에서 요금제와 모델 권한을 확인하세요."
    L10nLocale.Ru -> "Пар нет. Начните сеанс на хосте или проверьте тариф и доступ к моделям в CLI."
    L10nLocale.Es -> "No hay pares. Inicia una sesión en este host o revisa el plan y el acceso en la CLI."
}

private fun acpHint(s: L10n) = when (s.locale) {
    L10nLocale.Zh -> "仅列出上次 ACP 会话提供的组合。新会话会重新确认是否可用。"
    L10nLocale.En -> "Only pairings reported by ACP are listed. Each new session checks availability again."
    L10nLocale.Ja -> "ACP が提供した組のみ表示します。新しい会話で再確認します。"
    L10nLocale.Ko -> "ACP에서 제공한 조합만 표시합니다. 새 대화에서 지원 여부를 다시 확인합니다."
    L10nLocale.Ru -> "Показаны только пары из ACP. Новый сеанс проверит их доступность."
    L10nLocale.Es -> "Solo se muestran pares ofrecidos por ACP. Se comprueba su disponibilidad en cada sesión nueva."
}

private fun oldAgyHost(s: L10n) = when (s.locale) {
    L10nLocale.Zh -> "此主机不支持 AGY 设置，请更新主机或使用 CLI。"
    L10nLocale.En -> "AGY settings are unavailable. Update the host or use the CLI."
    L10nLocale.Ja -> "AGY 設定は未対応です。ホストを更新するか CLI を使用してください。"
    L10nLocale.Ko -> "AGY 설정을 지원하지 않습니다. 호스트를 업데이트하거나 CLI를 사용하세요."
    L10nLocale.Ru -> "Настройки AGY недоступны. Обновите хост или используйте CLI."
    L10nLocale.Es -> "Ajustes de AGY no disponibles. Actualiza el host o usa la CLI."
}

@Suppress("DEPRECATION")
@Composable
internal fun AgentPairingSettings(
    s: L10n, backend: AgentBackendInfo, state: AgentSettingsState,
    pairs: List<AgentOption>, selected: String?, enabled: Boolean, canSaveDefault: Boolean, signInMissing: Boolean,
    onDefault: () -> Unit, onRole: (String) -> Unit, onCredits: (Boolean) -> Unit, onReload: () -> Unit,
) {
    val agy = backend.id == "acp:agy"
    val command = if (agy) "/model" else "/fusion"
    val clipboard = LocalClipboardManager.current
    var copied by remember(backend.id, state.detection) { mutableStateOf(false) }
    val title = if (agy) s.agentAgyOrchestratorGroup else "Devin Fusion"
    DshSettingsSection(title = title, footer = pairingHint(s, agy)) {
        val old = backend.beforeFusion()
        val choose = canSaveDefault && pairs.isNotEmpty() && !old && !signInMissing
        val reason = when {
            old -> "${backend.version}  →  3000.10.20+"
            signInMissing -> s.agentSignInMissing
            pairs.isEmpty() -> noPairHint(s)
            agy -> null
            else -> acpHint(s)
        }
        DshSettingsRow(s.agentSettingsDefaults, Modifier.testTag("agent-pair-default"),
            subtitle = reason, value = if (choose) pairs.find { it.id == selected }?.label ?: s.commonDefault else null,
            enabled = enabled && choose, onClick = if (choose) onDefault else null)
        if (agy && !signInMissing) {
            val config = state.agySettings
            val catalog = state.agyCatalog
            if (state.agySettingsLoading || state.agyCatalogLoading || state.agySettingsSaving) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (state.agySettingsFailed || state.agyCatalogFailed || state.agySettingsUnsupported) {
                DshSettingsDivider()
                DshSettingsRow(if (state.agySettingsUnsupported) oldAgyHost(s) else s.agentAgySettingsLoadFailed,
                    Modifier.testTag("agy-orchestrator-retry"), value = s.commonRetry,
                    enabled = enabled && !state.agySettingsSaving, onClick = onReload)
            }
            if (config != null) {
                for (role in listOf("planner", "executor")) {
                    val planner = role == "planner"
                    val current = if (planner) config.planner else config.executor
                    val options = agyOrchestratorChoices(catalog, role, current)
                    val selectable = !state.agyCatalogFailed && !state.agyCatalogLoading &&
                        catalog.offersOrchestrator() && options.isNotEmpty()
                    val label = agyRoleSelection(options, current)?.label ?: current.ifBlank {
                        if (selectable) s.commonDefault else "—"
                    }
                    DshSettingsDivider()
                    DshSettingsRow(if (planner) s.agentAgyPlannerModel else s.agentAgyExecutorModel,
                        Modifier.testTag("agy-orchestrator-$role"), value = label,
                        enabled = enabled && selectable && !state.agySettingsSaving,
                        onClick = { onRole(role) })
                }
                DshSettingsDivider()
                DshSettingsSwitchRow(s.agentAgyUseG1Credits, config.useG1Credits, onCredits,
                    Modifier.testTag("agy-use-g1-credits"), subtitle = s.agentAgyUseG1CreditsHint,
                    enabled = enabled && !state.agySettingsSaving)
            }
        }
        if (!old) {
            DshSettingsDivider()
            DshSettingsRow("CLI · $command", Modifier.testTag("agent-pair-cli"),
                value = if (copied) s.commonCopied else s.commonCopy, showChevron = false,
                onClick = { clipboard.setText(AnnotatedString(command)); copied = true })
        }
    }
}
