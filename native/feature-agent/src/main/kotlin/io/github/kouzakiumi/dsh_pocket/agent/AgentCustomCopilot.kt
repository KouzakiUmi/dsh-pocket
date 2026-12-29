package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale

internal data class CopilotGuide(
    val plan: String,
    val setup: String,
    val account: String,
    val confirm: String,
)

internal fun copilotGuide(locale: L10nLocale) = when (locale) {
    L10nLocale.Zh -> CopilotGuide(
        "符合条件的个人可用 Copilot Free，额度有限，仅支持 Auto。",
        "先在运行 Agent 的主机终端安装并登录。用 npm 安装需要 Node.js 22 或更高版本。",
        "在 copilot 交互界面用 /user list 查看账号，用 /user switch 切换。环境变量里的令牌可能优先，请用 /user 核对后新建会话。",
        "确认这台主机已安装并登录 Copilot CLI？添加只会保存命令。请核对 GitHub 授权，只批准你信任的工具请求。",
    )
    L10nLocale.En -> CopilotGuide(
        "Eligible individuals can use Copilot Free with limited usage and Auto only.",
        "Install and sign in on the Agent host first. Installation with npm requires Node.js 22 or later.",
        "In interactive copilot, use /user list and /user switch. Environment tokens may take priority. Check /user before starting a new chat.",
        "Is Copilot CLI installed and signed in on this host? Adding it only saves the command. Review GitHub access and approve only trusted tool requests.",
    )
    L10nLocale.Ja -> CopilotGuide(
        "対象の個人は Copilot Free を利用できます。利用枠に上限があり、Auto のみ対応します。",
        "Agent のホスト端末でインストールしてログインしてください。npm でのインストールには Node.js 22 以上が必要です。",
        "copilot の対話画面で /user list で一覧を表示し、/user switch で切り替えます。環境変数のトークンが優先される場合があるので、/user で確認してから新しい会話を始めてください。",
        "このホストに Copilot CLI をインストールしてログインしましたか？ 追加時はコマンドのみ保存します。GitHub の権限を確認し、信頼できるツールの要求だけを許可してください。",
    )
    L10nLocale.Ko -> CopilotGuide(
        "대상 개인 사용자는 한도가 있는 Copilot Free를 Auto로만 사용할 수 있습니다.",
        "먼저 Agent 호스트 터미널에서 설치하고 로그인하세요. npm으로 설치하려면 Node.js 22 이상이 필요합니다.",
        "copilot 대화형 화면에서 /user list로 계정을 확인하고 /user switch로 전환하세요. 환경 변수의 토큰이 우선할 수 있으니 /user로 확인한 후 새 대화를 시작하세요.",
        "이 호스트에 Copilot CLI를 설치하고 로그인했나요? 추가하면 명령만 저장됩니다. GitHub 권한을 확인하고 신뢰하는 도구 요청만 승인하세요.",
    )
    L10nLocale.Ru -> CopilotGuide(
        "Для частных пользователей, отвечающих условиям, доступен Copilot Free с лимитом и только в режиме Auto.",
        "Сначала установите CLI и войдите на хосте Agent. Для установки через npm нужен Node.js 22 или новее.",
        "В copilot используйте /user list и /user switch. Токен из переменных окружения может иметь приоритет. Перед новым чатом проверьте аккаунт через /user.",
        "Copilot CLI установлен на этом хосте и вход выполнен? При добавлении сохраняется только команда. Проверьте доступ GitHub и разрешайте лишь доверенные запросы инструментов.",
    )
    L10nLocale.Es -> CopilotGuide(
        "Los usuarios particulares que cumplan los requisitos pueden usar Copilot Free con un límite de uso y solo en modo Auto.",
        "Instala e inicia sesión en el host del agente. Para instalar con npm necesitas Node.js 22 o posterior.",
        "En copilot, usa /user list y /user switch. Los tokens del entorno pueden tener prioridad. Comprueba la cuenta con /user antes de abrir otro chat.",
        "¿Has instalado Copilot CLI e iniciado sesión en este host? Solo se guardará el comando. Revisa el acceso a GitHub y aprueba solo las solicitudes de herramientas de confianza.",
    )
}

@Composable
internal fun CopilotSetup(guide: CopilotGuide) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        Modifier.fillMaxWidth().testTag("agent-custom-copilot-guide"),
        color = scheme.surfaceContainer, contentColor = scheme.onSurface, shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(guide.plan, style = type.labelLarge, color = scheme.primary)
            Text(guide.setup, style = type.bodySmall)
            SelectionContainer {
                Text("npm install -g @github/copilot\ncopilot login", style = type.bodySmall, fontFamily = FontFamily.Monospace)
            }
            Text(guide.account, style = type.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}
