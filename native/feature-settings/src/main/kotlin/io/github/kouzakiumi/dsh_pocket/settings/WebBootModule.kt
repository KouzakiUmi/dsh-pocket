package io.github.kouzakiumi.dsh_pocket.settings

import java.security.MessageDigest
import java.util.Base64

// Indexed by the exact frontend module in runtime/locks/dsh-*/package-lock.json.
// 0.4.0-rc.1 through rc.2 and 0.3.0-rc.1 through rc.4 have entries that need the
// same-origin upload hook. Older builds can be encountered over SSH. Do not
// modify other scripts, inline code or plugin bundles.
private const val client04rc2 = "assets/index-B4LutSwI.js"
private const val client04rc1 = "assets/index-BhM5BQUM.js"
private const val client03 = "assets/index-DhwETCdw.js"
private val webEntries = mapOf(
    client04rc2 to "h6NLSE3mrXLUG+eqTSc2INFJgG8TQUmr7mAa2Rpa7Sk=",
    client04rc1 to "KFUgUULFOLLsW6fEGufIKHF/SbtPL8DDSUnS1Cc2u1Q=",
    client03 to "+l58PeHOIds3zJWriCFOEhJ93T8aJd7ImMH6gaWN9QQ=",
    "assets/index-BgUyXZcc.js" to "x+mCFmD34PBSTMfLGjdaUXHuu+aOFnuA0pC9LqORKG0=",
    "assets/index-BXV-oxvX.js" to "Dz/GuFfk+L1NaWGc4QECQM2qpEOr8IJlMqJO+PbjLvA=",
)
private val uploadEntries = setOf(client04rc2, client04rc1, client03)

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

// FileUploadRuntime chooses its transport once at boot. Its default Blob
// worker cannot run under worker-src 'none'. Use the official fetch hook for
// this one route and retain the normal cookie, cancellation and response flow.
internal const val WEB_UPLOAD_TRANSPORT = """
(() => {
    if (globalThis.__DSH_FILE_UPLOAD__ !== undefined) return;
    const route = 'api/session/uploadFileBinary';
    const send = globalThis.fetch.bind(globalThis);
    globalThis.__DSH_FILE_UPLOAD__ = {
        async fetch(path, init) {
            if (typeof path !== 'string' || !path.startsWith(route + '?') || path.includes('#') ||
                !init || init.method !== 'POST') throw new TypeError('Invalid upload request');
            const url = new URL(path, document.baseURI);
            if (url.origin !== location.origin || url.pathname !== '/' + route || url.username ||
                url.password || !url.searchParams.get('sessionId')) throw new TypeError('Invalid upload target');
            return send(url.href, {
                method: 'POST', body: init.body, signal: init.signal,
                headers: { 'content-type': 'application/octet-stream' },
                ...(init.duplex === 'half' ? { duplex: 'half' } : {}),
                mode: 'same-origin', credentials: 'same-origin', redirect: 'error'
            });
        }
    };
})();
"""

internal fun webBootModule(html: String, read: (String) -> ByteArray): WebBootModule? {
    val entry = webEntries.entries.singleOrNull { (path, _) ->
        """<script type="module" crossorigin src="./$path"></script>""" in html
    } ?: return null
    // The authenticated HTML never supplies a URL for the signed reader.
    val bytes = read(entry.key)
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    check(Base64.getEncoder().encodeToString(digest) == entry.value)
    val upload = if (entry.key in uploadEntries) WEB_UPLOAD_TRANSPORT else ""
    val script = upload + deferWebEvaluator(bytes.decodeToString())
    return WebBootModule(entry.key, script.encodeToByteArray())
}
