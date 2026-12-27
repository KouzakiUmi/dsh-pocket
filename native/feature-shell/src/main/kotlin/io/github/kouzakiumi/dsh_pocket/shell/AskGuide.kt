package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.design.GuideTopic
import io.github.kouzakiumi.dsh_pocket.core.platform.entry.IncomingShareFile
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.core.protocol.WorkspaceFileUploadCarrier
import java.io.IOException

internal fun GuideTopic.question(strings: L10n) = when (this) {
    GuideTopic.Overview -> strings.askAiQuestionOverview
    GuideTopic.PhoneControl -> strings.askAiQuestionPhoneControl
    GuideTopic.PhoneAlways -> strings.askAiQuestionPhoneAlways
    GuideTopic.AppRules -> strings.askAiQuestionAppRules
    GuideTopic.FullAccess -> strings.askAiQuestionFullAccess
    GuideTopic.PhoneFiles -> strings.askAiQuestionPhoneFiles
    GuideTopic.AllowForChat -> strings.askAiQuestionAllowForChat
    GuideTopic.Plugins -> strings.askAiQuestionPlugins
    GuideTopic.Remote -> strings.askAiQuestionRemote
}

internal class GuideFill(val text: String, val file: IncomingShareFile? = null, val note: String? = null)

internal fun DshCarrier.acceptsGuide() = allowsEndpoint("fileUploads/upload") ||
    (this as? WorkspaceFileUploadCarrier)?.workspaceFileConnection?.capabilities?.contains("workspace.upload.v1") == true

/** Mirror state/ask_ai.dart. Only the packaged topic path is read, never a query-controlled filename. */
internal fun ShellEntry.Guide.prepare(
    strings: L10n, local: Boolean, acceptsFiles: Boolean, read: (String) -> ByteArray,
): GuideFill {
    if (local) return GuideFill("/dsh-go-guide $question")
    if (acceptsFiles) {
        val lang = if (strings.locale == L10nLocale.Zh) "zh" else "en"
        val data = try { read("skills/dsh-go-guide/$lang-${topic.page}.md") } catch (_: IOException) { null }
        if (data != null && data.isNotEmpty()) {
            return GuideFill(strings.askAiWithGuide(question),
                IncomingShareFile("dsh-go-guide-${topic.page.substringAfter('-')}.md", "text/markdown", data))
        }
    }
    return GuideFill(strings.askAiAboutApp(question), note = strings.askAiNoGuide)
}

internal fun mergeGuideText(existing: String, incoming: String) =
    existing.trimEnd().let { if (it.isEmpty()) incoming else "$it\n\n$incoming" }
