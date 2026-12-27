package io.github.kouzakiumi.dsh_pocket.settings

import java.security.MessageDigest
import java.util.Base64

// Indexed by the exact frontend module in runtime/locks/dsh-*/package-lock.json.
// 0.3.0-rc.1 through rc.4 ship the same browser entry. The older builds can be
// encountered over SSH. Do not modify other scripts, inline code or plugin bundles.
private val webEntries = mapOf(
    "assets/index-DhwETCdw.js" to "+l58PeHOIds3zJWriCFOEhJ93T8aJd7ImMH6gaWN9QQ=",
    "assets/index-BgUyXZcc.js" to "x+mCFmD34PBSTMfLGjdaUXHuu+aOFnuA0pC9LqORKG0=",
    "assets/index-BXV-oxvX.js" to "Dz/GuFfk+L1NaWGc4QECQM2qpEOr8IJlMqJO+PbjLvA=",
)

internal class WebBootModule(val path: String, val bytes: ByteArray)

/** The bundled Cordis loader constructs its !!js evaluator at module import, before
 * it can even draw the boot page. Defer just that constructor until an expression
 * is actually requested. ClientEntries.create passes {name} and uses the host's
 * already resolved synced config. CSP still forbids arbitrary string compilation. */
internal fun deferWebEvaluator(source: String): String {
    val constructor = """new Function("ctx","expr",`
  with (ctx) {
    return eval(expr)
  }
`)"""
    val start = source.indexOf(constructor)
    check(start >= 0 && start == source.lastIndexOf(constructor))
    return source.replaceRange(start, start + constructor.length, "((ctx,expr)=>($constructor)(ctx,expr))")
}

internal fun webBootModule(html: String, read: (String) -> ByteArray): WebBootModule? {
    val entry = webEntries.entries.singleOrNull { (path, _) ->
        """<script type="module" crossorigin src="./$path"></script>""" in html
    } ?: return null
    // The authenticated HTML never supplies a URL for the signed reader.
    val bytes = read(entry.key)
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    check(Base64.getEncoder().encodeToString(digest) == entry.value)
    return WebBootModule(entry.key, deferWebEvaluator(bytes.decodeToString()).encodeToByteArray())
}
