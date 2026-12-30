package io.github.kouzakiumi.dsh_pocket.core.platform.l10n

// Older Agent Hosts send localized display strings, including terminal-specific advice.
// Recognize their templates only. An unrecognized diagnostic is useful exactly as received.
private val cliDrift = Regex("""(Claude CLI|codex) ([A-Za-z0-9.+_-]+) is not validated with this dsh-tui [(]validated: ([A-Za-z0-9.+_, -]+)[)]; continuing""")
private val cliDriftZh = Regex("""(Claude CLI|codex) ([A-Za-z0-9.+_-]+) 未经本版 dsh-tui 验证（已验证：([A-Za-z0-9.+_, -]+)），继续运行""")
private val missingSdk = Regex("""The Claude Agent SDK is not installed: run pnpm add @anthropic-ai/claude-agent-sdk@([A-Za-z0-9.+_-]+) in the dsh-tui install directory""")
private val missingSdkZh = Regex("""未安装 Claude Agent SDK：在 dsh-tui 安装目录运行 pnpm add @anthropic-ai/claude-agent-sdk@([A-Za-z0-9.+_-]+)""")

// ACP emits these exact English or Chinese templates for both account and API
// authentication failures. A bare 401 or CLI-specific diagnostic is not enough.
fun isAgentAuthenticationFailure(message: String): Boolean = when (message) {
    "需要登录。请使用 /login，之后自行重新提交消息。",
    "Authentication is required. Use /login, then submit your message again.",
    "agent 要求先登录。请在外部终端使用 agent 的 CLI 登录，然后重新打开会话。",
    "The agent requires authentication. Sign in outside this session using its CLI, then open it again." -> true
    else -> false
}

val L10n.agentAuthenticationFailure: String
    get() = when (locale) {
        L10nLocale.Zh -> "认证失败。请检查主机上的 CLI 登录状态或当前渠道的 API 密钥，修复后手动重发。"
        L10nLocale.En -> "Authentication failed. Check the CLI sign-in on the host or the current channel’s API key, then resend manually."
        L10nLocale.Ja -> "認証に失敗しました。ホストの CLI のログイン状態か現在のチャネルの API キーを確認し、手動で再送してください。"
        L10nLocale.Ko -> "인증에 실패했습니다. 호스트의 CLI 로그인 상태나 현재 채널의 API 키를 확인한 후 직접 다시 보내세요."
        L10nLocale.Ru -> "Ошибка авторизации. Проверьте вход в CLI на хосте или ключ API текущего канала и отправьте сообщение вручную."
        L10nLocale.Es -> "Error de autenticación. Comprueba la sesión de la CLI en el host o la clave de API del canal actual y reenvía el mensaje manualmente."
    }

/** For Agent Host notices, errors and setup hints only. Never pass transcript or command output. */
fun agentHostPrompt(text: String, strings: L10n? = null): String {
    if ("dsh-tui" !in text) return text
    val first = text.substringBefore('\n').trimEnd('\r')
    val locale = strings?.locale ?: if ('验' in first || '未' in first) L10nLocale.Zh else L10nLocale.En
    val drift = cliDrift.matchEntire(first) ?: cliDriftZh.matchEntire(first)
    val missing = missingSdk.matchEntire(first) ?: missingSdkZh.matchEntire(first)
    val display = when {
        drift != null -> {
            val (name, version, validated) = drift.destructured
            val cli = if (name == "codex") "Codex CLI" else name
            when (locale) {
                L10nLocale.Zh -> "当前主机尚未验证 $cli $version，已验证版本为 $validated。本次会话将继续运行。"
                L10nLocale.En -> "$cli $version has not been verified on this host. Verified version: $validated. The session will continue."
                L10nLocale.Ja -> "このホストでは $cli $version は未検証です。検証済みのバージョンは $validated です。セッションを続行します。"
                L10nLocale.Ko -> "이 호스트에서 $cli $version 버전은 아직 검증되지 않았습니다. 검증된 버전은 $validated 입니다. 세션을 계속합니다."
                L10nLocale.Ru -> "$cli $version не проверен на этом хосте. Проверенная версия: $validated. Сеанс продолжится."
                L10nLocale.Es -> "$cli $version aún no se ha verificado en este host. Versión verificada: $validated. La sesión continuará."
            }
        }
        missing != null -> {
            val version = missing.groupValues[1]
            when (locale) {
                L10nLocale.Zh -> "主机缺少 Claude Agent SDK。请在主机上安装 Claude Agent SDK $version 后重试。"
                L10nLocale.En -> "Claude Agent SDK is missing. Install Claude Agent SDK $version on the host and try again."
                L10nLocale.Ja -> "Claude Agent SDK が見つかりません。ホストに Claude Agent SDK $version をインストールしてから、もう一度お試しください。"
                L10nLocale.Ko -> "Claude Agent SDK가 없습니다. 호스트에 Claude Agent SDK $version 버전을 설치하고 다시 시도하세요."
                L10nLocale.Ru -> "Нет Claude Agent SDK. Установите Claude Agent SDK $version на хосте и повторите попытку."
                L10nLocale.Es -> "Falta Claude Agent SDK. Instala Claude Agent SDK $version en el host y vuelve a intentarlo."
            }
        }
        first == "dsh-tui: Claude session input is closed" -> when (locale) {
            L10nLocale.Zh -> "Claude 会话已停止接收消息。请重新连接后重试。"
            L10nLocale.En -> "The Claude session is no longer accepting messages. Reconnect and try again."
            L10nLocale.Ja -> "Claude セッションはメッセージを受け付けていません。再接続してから、もう一度お試しください。"
            L10nLocale.Ko -> "Claude 세션이 더 이상 메시지를 받지 않습니다. 다시 연결한 후 시도하세요."
            L10nLocale.Ru -> "Сеанс Claude больше не принимает сообщения. Подключитесь заново и повторите попытку."
            L10nLocale.Es -> "La sesión de Claude ya no acepta mensajes. Vuelve a conectarte e inténtalo de nuevo."
        }
        else -> return text
    }
    // The Host may append the actual CLI path or another diagnostic on a second line.
    return display + text.substring(first.length)
}

fun agentStallPrompt(text: String, strings: L10n?): String {
    val message = text.removeSuffix("，可按 Esc 中断").removeSuffix("; press Esc to interrupt")
    if (strings == null || (message != "模型长时间无响应" && message != "The model has not responded for a long time")) return message
    return when (strings.locale) {
        L10nLocale.Zh -> "模型长时间无响应"
        L10nLocale.En -> "The model has not responded for a long time"
        L10nLocale.Ja -> "モデルから長時間応答がありません"
        L10nLocale.Ko -> "모델이 오랫동안 응답하지 않았습니다"
        L10nLocale.Ru -> "Модель долго не отвечает"
        L10nLocale.Es -> "El modelo lleva mucho tiempo sin responder"
    }
}
