package io.github.kouzakiumi.dsh_pocket.agent

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.github.kouzakiumi.dsh_pocket.core.design.*
import androidx.compose.ui.unit.dp
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale

internal data class AgentPresetGuide(
    val plan: String,
    val setup: String,
    val account: String,
    val confirm: String,
)

private fun copilotGuide(locale: L10nLocale) = when (locale) {
    L10nLocale.Zh -> AgentPresetGuide(
        "符合条件的个人可用 Copilot Free，额度有限，仅支持 Auto。",
        "先在运行 Agent 的主机终端安装并登录。用 npm 安装需要 Node.js 22 或更高版本。",
        "在 copilot 交互界面用 /user list 查看账号，用 /user switch 切换。环境变量里的令牌可能优先，请用 /user 核对后新建会话。",
        "确认这台主机已安装并登录 Copilot CLI？添加只会保存命令。请核对 GitHub 授权，只批准你信任的工具请求。",
    )
    L10nLocale.En -> AgentPresetGuide(
        "Eligible individuals can use Copilot Free with limited usage and Auto only.",
        "Install and sign in on the Agent host first. Installation with npm requires Node.js 22 or later.",
        "In interactive copilot, use /user list and /user switch. Environment tokens may take priority. Check /user before starting a new chat.",
        "Is Copilot CLI installed and signed in on this host? Adding it only saves the command. Review GitHub access and approve only trusted tool requests.",
    )
    L10nLocale.Ja -> AgentPresetGuide(
        "対象の個人は Copilot Free を利用できます。利用枠に上限があり、Auto のみ対応します。",
        "Agent のホスト端末でインストールしてログインしてください。npm でのインストールには Node.js 22 以上が必要です。",
        "copilot の対話画面で /user list で一覧を表示し、/user switch で切り替えます。環境変数のトークンが優先される場合があるので、/user で確認してから新しい会話を始めてください。",
        "このホストに Copilot CLI をインストールしてログインしましたか？ 追加時はコマンドのみ保存します。GitHub の権限を確認し、信頼できるツールの要求だけを許可してください。",
    )
    L10nLocale.Ko -> AgentPresetGuide(
        "대상 개인 사용자는 한도가 있는 Copilot Free를 Auto로만 사용할 수 있습니다.",
        "먼저 Agent 호스트 터미널에서 설치하고 로그인하세요. npm으로 설치하려면 Node.js 22 이상이 필요합니다.",
        "copilot 대화형 화면에서 /user list로 계정을 확인하고 /user switch로 전환하세요. 환경 변수의 토큰이 우선할 수 있으니 /user로 확인한 후 새 대화를 시작하세요.",
        "이 호스트에 Copilot CLI를 설치하고 로그인했나요? 추가하면 명령만 저장됩니다. GitHub 권한을 확인하고 신뢰하는 도구 요청만 승인하세요.",
    )
    L10nLocale.Ru -> AgentPresetGuide(
        "Для частных пользователей, отвечающих условиям, доступен Copilot Free с лимитом и только в режиме Auto.",
        "Сначала установите CLI и войдите на хосте Agent. Для установки через npm нужен Node.js 22 или новее.",
        "В copilot используйте /user list и /user switch. Токен из переменных окружения может иметь приоритет. Перед новым чатом проверьте аккаунт через /user.",
        "Copilot CLI установлен на этом хосте и вход выполнен? При добавлении сохраняется только команда. Проверьте доступ GitHub и разрешайте лишь доверенные запросы инструментов.",
    )
    L10nLocale.Es -> AgentPresetGuide(
        "Los usuarios particulares que cumplan los requisitos pueden usar Copilot Free con un límite de uso y solo en modo Auto.",
        "Instala e inicia sesión en el host del agente. Para instalar con npm necesitas Node.js 22 o posterior.",
        "En copilot, usa /user list y /user switch. Los tokens del entorno pueden tener prioridad. Comprueba la cuenta con /user antes de abrir otro chat.",
        "¿Has instalado Copilot CLI e iniciado sesión en este host? Solo se guardará el comando. Revisa el acceso a GitHub y aprueba solo las solicitudes de herramientas de confianza.",
    )
}

internal fun GuidedAgent.guide(locale: L10nLocale) = when (this) {
    GuidedAgent.Copilot -> copilotGuide(locale)
    GuidedAgent.Autohand -> when (locale) {
        L10nLocale.Zh -> AgentPresetGuide(
            "免费账号可用 Fantail，受时段和月度额度限制。",
            "在运行 Agent 的电脑上安装官方 CLI。使用 npm 需要 Node.js 22 或更新版本。",
            "在设置中登录 Autohand 并选择 Fantail。已有配置可用 autohand --login。其他模型或自带密钥可能产生费用。",
            "已在主机配置 Autohand 和模型？添加仅保存 ACP 命令。请核对模型费用，逐项审核工具权限。",
        )
        L10nLocale.En -> AgentPresetGuide(
            "Free accounts include Fantail with rolling and monthly credit limits.",
            "Install the official CLI on the Agent host. npm requires Node.js 22 or later.",
            "Sign in and select Fantail during setup. For an existing config, run autohand --login. Other models or personal keys may incur charges.",
            "Is Autohand configured on this host? Adding only saves the ACP command. Check model costs and review tool requests.",
        )
        L10nLocale.Ja -> AgentPresetGuide(
            "無料アカウントでは時間枠と月間上限の範囲で Fantail が使えます。",
            "Agent を実行するパソコンに公式 CLI をインストールしてください。npm には Node.js 22 以降が必要です。",
            "初期設定でログインし、Fantail を選びます。設定済みなら autohand --login が使えます。ほかのモデルや個人のキーでは料金が発生する場合があります。",
            "ホストで Autohand を設定しましたか？ ACP コマンドだけを保存します。料金とツールの権限を確認してください。",
        )
        L10nLocale.Ko -> AgentPresetGuide(
            "무료 계정은 시간대별 및 월별 한도 내에서 Fantail을 사용할 수 있습니다.",
            "Agent가 실행되는 컴퓨터에 공식 CLI를 설치하세요. npm에는 Node.js 22 이상이 필요합니다.",
            "설정에서 로그인하고 Fantail을 선택하세요. 이미 설정했다면 autohand --login을 사용하세요. 다른 모델이나 개인 키 사용 시 비용이 발생할 수 있습니다.",
            "호스트에 Autohand를 설정했나요? ACP 명령만 저장합니다. 요금과 도구 권한을 확인하세요.",
        )
        L10nLocale.Ru -> AgentPresetGuide(
            "Fantail доступен бесплатно с лимитами на период и месяц.",
            "Установите официальную CLI на компьютере агента. Для npm нужен Node.js 22 или новее.",
            "Войдите и выберите Fantail при настройке. Для готовой конфигурации используйте autohand --login. Другие модели и личные ключи могут тарифицироваться.",
            "Autohand настроен на хосте? Сохранится только команда ACP. Проверьте тариф и разрешения инструментов.",
        )
        L10nLocale.Es -> AgentPresetGuide(
            "Las cuentas gratuitas incluyen Fantail con límites por periodo y por mes.",
            "Instala la CLI oficial en el equipo del agente. Para npm se requiere Node.js 22 o posterior.",
            "Inicia sesión y elige Fantail. Si ya lo configuraste, usa autohand --login. Otros modelos y claves propias pueden generar cargos.",
            "¿Configuraste Autohand en el host? Solo se guardará el comando ACP. Revisa tarifas y permisos de herramientas.",
        )
    }
    GuidedAgent.Junie -> when (locale) {
        L10nLocale.Zh -> AgentPresetGuide(
            "符合条件的 JetBrains 账号可免费使用 Junie Lite，有容量限制。",
            "在运行 Agent 的电脑上按 JetBrains 官方指南安装 Junie CLI，然后在可信工作区启动。",
            "用 JetBrains 账号登录，在 /model 中确认 Junie Lite。API 密钥和其他模型可能产生费用。",
            "已在主机登录 Junie 并确认模型？添加仅保存 ACP 命令。请逐项审核工具权限。",
        )
        L10nLocale.En -> AgentPresetGuide(
            "Eligible JetBrains accounts include free Junie Lite with capacity limits.",
            "Follow the official JetBrains guide to install Junie CLI on the Agent host. Start it in a trusted workspace.",
            "Sign in with a JetBrains account and check Junie Lite in /model. API keys and other models may incur charges.",
            "Is Junie signed in with your intended model on this host? Adding only saves the ACP command. Review tool permissions.",
        )
        L10nLocale.Ja -> AgentPresetGuide(
            "対象の JetBrains アカウントで Junie Lite を無料で利用できます。容量制限があります。",
            "ホストのパソコンで公式ガイドに従い Junie CLI をインストールし、信頼できる作業場所で起動します。",
            "JetBrains アカウントでログインし /model で Junie Lite を確認します。API キーやほかのモデルでは料金が発生する場合があります。",
            "ホストで Junie にログインしモデルを確認しましたか？ ACP コマンドだけを保存します。ツールの権限を確認してください。",
        )
        L10nLocale.Ko -> AgentPresetGuide(
            "지원되는 JetBrains 계정은 용량 제한 내에서 Junie Lite를 무료로 이용할 수 있습니다.",
            "호스트 컴퓨터에 공식 가이드에 따라 Junie CLI를 설치하고 신뢰하는 작업 공간에서 시작하세요.",
            "JetBrains 계정으로 로그인하고 /model에서 Junie Lite를 확인하세요. API 키와 다른 모델에는 비용이 발생할 수 있습니다.",
            "호스트에서 Junie에 로그인하고 모델을 확인했나요? ACP 명령만 저장합니다. 도구 권한을 확인하세요.",
        )
        L10nLocale.Ru -> AgentPresetGuide(
            "Для подходящих аккаунтов JetBrains доступен бесплатный Junie Lite с ограничениями по нагрузке.",
            "Установите Junie CLI по инструкции JetBrains на компьютере агента. Запустите в доверенном проекте.",
            "Войдите через JetBrains и проверьте Junie Lite в /model. Ключи API и другие модели могут тарифицироваться.",
            "Вы вошли в Junie и проверили модель на хосте? Сохранится только команда ACP. Проверяйте разрешения инструментов.",
        )
        L10nLocale.Es -> AgentPresetGuide(
            "Las cuentas de JetBrains que cumplan los requisitos incluyen Junie Lite gratis con límites de capacidad.",
            "Instala Junie CLI en el equipo del agente siguiendo la guía de JetBrains. Iníciala en un espacio de confianza.",
            "Inicia sesión con JetBrains y comprueba Junie Lite en /model. Las claves de API y otros modelos pueden generar cargos.",
            "¿Has iniciado sesión y verificado el modelo de Junie en el host? Solo se guardará el comando ACP. Revisa los permisos de herramientas.",
        )
    }
}

@Composable
internal fun AgentPresetSetup(agent: GuidedAgent, guide: AgentPresetGuide) {
    val scheme = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        Modifier.fillMaxWidth().testTag("agent-custom-${agent.tag}-guide"),
        color = scheme.surfaceContainer, contentColor = scheme.onSurface, shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(guide.plan, style = type.labelLarge, color = scheme.primary)
            Text(guide.setup, style = type.bodySmall)
            SelectionContainer {
                Text(agent.setup, style = DshThemeTokens.style.codeTextStyle(type.bodySmall))
            }
            Text(guide.account, style = type.bodySmall, color = scheme.onSurfaceVariant)
        }
    }
}
