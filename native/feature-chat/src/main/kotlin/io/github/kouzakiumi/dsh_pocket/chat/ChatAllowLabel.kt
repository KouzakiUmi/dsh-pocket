package io.github.kouzakiumi.dsh_pocket.chat

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAllowSimilar
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.chatAllowSimilarRule

private val alwaysPrefix = Regex(
    """^(?:always\s+allow|allow\s+always|always|总是允许|始终允许)[\s:：·-]*""", RegexOption.IGNORE_CASE,
)

/** A backend's persistent rule is narrower than granting the whole conversation. */
fun formatAllowAlwaysLabel(strings: L10n, raw: String?): String {
    val scope = raw.orEmpty().trim().replaceFirst(alwaysPrefix, "").trim()
    return if (scope.isEmpty()) strings.chatAllowSimilar else strings.chatAllowSimilarRule(scope)
}
