package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchField
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchPatch
import io.github.kouzakiumi.dsh_pocket.core.protocol.CodexLaunchSettings

private data class LaunchText(
    val group: String, val docs: String, val tools: String, val inherit: String,
    val timing: String, val docsHint: String, val toolsHint: String,
) {
    fun title(field: CodexLaunchField) = if (field == CodexLaunchField.ProjectDocs) docs else tools
}

private fun launchText(locale: L10nLocale) = when (locale) {
    L10nLocale.Zh -> LaunchText(
        "Codex 启动设置", "项目说明上限", "单次工具输出上限", "跟随 CLI",
        "在此主机新建会话或结束进程后恢复会话时生效。不会修改全局配置。上限越高，可能占用的上下文越多。",
        "同一项目路径下的 AGENTS.md 共用此上限，默认通常为 32 KiB。遇到截断提示时，可选择大于文件总量的预设。全局和线程说明另计。",
        "控制写入会话历史的单次工具输出长度。部分模型按字节估算，工具本身也可能提前截断输出。",
    )
    L10nLocale.En -> LaunchText(
        "Codex launch settings", "Project instructions", "Single tool output", "Use CLI setting",
        "Applies to new sessions and resumes after stopping the process on this host. Global settings remain unchanged. Larger limits may use more context.",
        "Project files such as AGENTS.md share this byte limit. The usual CLI default is 32 KiB. The reported total may include global and thread instructions outside this limit.",
        "Limits each tool result stored in history. Some models estimate bytes, and tools can truncate output earlier.",
    )
    L10nLocale.Ja -> LaunchText(
        "Codex 起動設定", "プロジェクト指示の上限", "ツール出力の上限", "CLI 設定に従う",
        "このホストの新規会話とプロセス終了後の再開時に適用されます。グローバル設定は変更されません。上限を増やすとコンテキストの消費が増える場合があります。",
        "AGENTS.md などのプロジェクト指示ファイルの合計バイト数です。通常は 32 KiB です。表示された合計に含まれるグローバル指示やスレッド指示は対象外です。",
        "履歴に保存するツールの出力 1 回分の長さです。モデルによってはバイト換算され、ツール側で先に切り詰める場合もあります。",
    )
    L10nLocale.Ko -> LaunchText(
        "Codex 시작 설정", "프로젝트 지침 한도", "도구 출력 한도", "CLI 설정 사용",
        "이 호스트의 새 대화 또는 프로세스 종료 후 재개 시 적용됩니다. 전역 설정은 변경되지 않습니다. 한도를 늘리면 더 많은 컨텍스트를 사용할 수 있습니다.",
        "AGENTS.md 등 프로젝트 지침 파일에 적용되는 총 바이트 한도입니다. 일반적인 기본값은 32 KiB입니다. 표시된 총량에 포함된 전역 및 스레드 지침은 이 한도에 포함되지 않습니다.",
        "기록에 저장할 도구 결과 한 건의 길이입니다. 일부 모델은 바이트로 추정하며 도구가 출력을 먼저 자를 수 있습니다.",
    )
    L10nLocale.Ru -> LaunchText(
        "Запуск Codex", "Инструкции проекта", "Один вывод инструмента", "Настройка CLI",
        "Применяется к новым сеансам и возобновлению после завершения процесса на этом хосте. Глобальные настройки сохраняются. Большие лимиты могут занять больше контекста.",
        "Общий размер файлов проекта, включая AGENTS.md. Обычно CLI использует 32 KiB. Сумма в предупреждении может включать глобальные инструкции и инструкции ветки вне этого лимита.",
        "Ограничивает один результат инструмента в истории. Модель может оценивать размер в байтах, а инструмент может обрезать вывод раньше.",
    )
    L10nLocale.Es -> LaunchText(
        "Inicio de Codex", "Instrucciones del proyecto", "Salida por herramienta", "Usar ajuste de CLI",
        "Se aplica a sesiones nuevas o reanudadas tras cerrar el proceso en este host. La configuración global se conserva. Los límites altos pueden consumir más contexto.",
        "Los archivos del proyecto como AGENTS.md comparten este límite en bytes. El valor habitual de la CLI es 32 KiB. El total indicado puede incluir instrucciones globales y del hilo ajenas al límite.",
        "Limita cada resultado de herramienta en el historial. Algunos modelos estiman el tamaño en bytes. La herramienta puede truncar la salida antes.",
    )
}

internal fun CodexLaunchField.parseBudget(raw: String): Int? {
    if (raw.isEmpty() || raw.any { it !in '0'..'9' }) return null
    return raw.toIntOrNull()?.takeIf { it in range }
}

private fun CodexLaunchField.display(value: Int) = when {
    this == CodexLaunchField.ToolOutput -> "$value tokens"
    value % 1024 == 0 -> "${value / 1024} KiB"
    else -> "$value B"
}

@Composable
internal fun CodexLaunchSection(
    s: L10n, settings: CodexLaunchSettings, enabled: Boolean,
    onSave: (CodexLaunchSettings, CodexLaunchPatch) -> Unit,
) {
    val text = remember(s.locale) { launchText(s.locale) }
    var editing by remember { mutableStateOf<Pair<CodexLaunchSettings, CodexLaunchField>?>(null) }
    DshSettingsSection(title = text.group, footer = text.timing) {
        for (field in CodexLaunchField.entries) {
            if (field == CodexLaunchField.ToolOutput) DshSettingsDivider()
            DshSettingsRow(text.title(field), Modifier.testTag("codex-launch-${field.key}"),
                subtitle = field.key, value = settings[field]?.let { field.display(it) } ?: text.inherit,
                enabled = enabled, onClick = { editing = settings to field })
        }
    }
    // An identical-looking snapshot on a different connection cannot inherit a draft.
    val (shown, field) = editing ?: return
    if (shown !== settings || !enabled) {
        LaunchedEffect(shown, enabled) { editing = null }
        return
    }
    CodexLaunchEditor(s, text, field, shown[field],
        save = { value ->
            if (editing?.first === shown && editing?.second == field) {
                editing = null
                onSave(shown, CodexLaunchPatch(field, value))
            }
        },
        dismiss = { editing = null },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CodexLaunchEditor(
    s: L10n, text: LaunchText, field: CodexLaunchField, current: Int?,
    save: (Int?) -> Unit, dismiss: () -> Unit,
) {
    val docs = field == CodexLaunchField.ProjectDocs
    val unit = if (!docs) "tokens" else when (s.locale) {
        L10nLocale.Zh -> "字节数"
        L10nLocale.En -> "Bytes"
        L10nLocale.Ja -> "バイト数"
        L10nLocale.Ko -> "바이트"
        L10nLocale.Ru -> "Байты"
        L10nLocale.Es -> "Bytes"
    }
    val choices = if (docs) listOf(131_072, 262_144) else listOf(8192, 16384)
    var input by remember(field, current) { mutableStateOf(current?.toString().orEmpty()) }
    val value = field.parseBudget(input)
    DshBottomSheet(onDismissRequest = dismiss, title = text.title(field), closeContentDescription = s.commonClose) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
            .padding(horizontal = 18.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(field.key, style = DshThemeTokens.style.codeTextStyle(MaterialTheme.typography.labelMedium))
            Text(if (docs) text.docsHint else text.toolsHint, style = MaterialTheme.typography.bodyMedium)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (preset in choices) {
                    FilterChip(selected = value == preset, onClick = { input = preset.toString() },
                        label = { Text(field.display(preset)) }, modifier = Modifier.testTag("codex-launch-preset-$preset"))
                }
            }
            OutlinedTextField(
                value = input, onValueChange = { input = it },
                modifier = Modifier.fillMaxWidth().testTag("codex-launch-input"), singleLine = true,
                label = { Text(unit) }, isError = input.isNotEmpty() && value == null,
                supportingText = {
                    if (docs) Text("1 KiB – 1 MiB   (1024 – 1048576 B)")
                    else Text("${field.range.first} – ${field.range.last} $unit")
                },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Text(text.timing, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = { value?.let(save) }, enabled = value != null && value != current,
                modifier = Modifier.fillMaxWidth().testTag("codex-launch-save")) { Text(s.commonSave) }
            TextButton(onClick = { save(null) }, enabled = current != null,
                modifier = Modifier.fillMaxWidth().testTag("codex-launch-reset")) { Text(text.inherit) }
        }
    }
}
