package io.github.kouzakiumi.dsh_pocket.shell

import java.io.File
import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject

internal enum class UpdateTask { Idle, Downloading, Verifying, Ready, Installing, Permission, Failed }

internal enum class UpdateIssue {
    Network, Unavailable, Checksum, Storage, Space, Settings, Cancelled, Unconfirmed,
    Signature, Package, Downgrade, Incompatible, Invalid, Blocked, Install;

    val browserOnly get() = this == Signature || this == Downgrade || this == Incompatible
    val discard get() = this == Package || this == Checksum || this == Invalid
}

internal class UpdateFailure(val issue: UpdateIssue) : IOException()

internal enum class UpdateRoute { System, Shizuku, Adb }

internal data class UpdateRoutes(
    val shizuku: Boolean = false, val granted: Boolean = false, val uid: Long? = null, val paired: Boolean = false,
) {
    fun accepts(route: UpdateRoute, port: String) = when (route) {
        UpdateRoute.System -> port.isEmpty()
        UpdateRoute.Shizuku -> shizuku && (uid == null || uid == 2000L) && port.isEmpty()
        UpdateRoute.Adb -> paired && (port.isEmpty() || (port.all { it in '0'..'9' } && (port.toIntOrNull() ?: 0) in 1..65535))
    }

    companion object {
        fun read(info: Map<String, Any?>): UpdateRoutes {
            val service = info["shizuku"] as? Map<*, *>
            val adb = info["adb"] as? Map<*, *>
            return UpdateRoutes(service?.get("installed") == true,
                service?.get("running") == true && service?.get("granted") == true,
                (service?.get("uid") as? Number)?.toLong(), adb?.get("paired") == true)
        }
    }
}

internal data class InstalledPocket(val name: String = "", val code: Long = 0) {
    override fun toString() = "$name+$code"
    fun accepts(offer: PocketRelease) = offer.code > code && offer.newer(name, code)
}

internal data class UpdateReceipt(val status: String = "none", val error: String? = null, val canEnd: Boolean = false) {
    val unresolved get() = status == "pending" || status == "unknown"
    val verified get() = status == "installed" || status == "superseded"

    // Losing a journal during a read cannot turn an uncertain dispatch into a retryable one.
    fun refreshed(next: UpdateReceipt, acknowledged: Boolean): UpdateReceipt =
        if (unresolved && next.status == "none" && !(acknowledged && canEnd)) this else next

    companion object {
        fun read(result: Map<String, Any?>, current: InstalledPocket): UpdateReceipt {
            val status = result["state"] as? String ?: return UpdateReceipt("unknown")
            val target = (result["versionCode"] as? Number)?.toLong() ?: 0L
            val confirmed = when (status) {
                "installed" -> target > 0 && current.code == target
                "superseded" -> target > 0 && current.code > target
                "none", "unknown", "pending", "failed" -> true
                else -> false
            }
            if (!confirmed) return UpdateReceipt("unknown", "outcomeUnknown")
            return UpdateReceipt(status, result["errorCode"] as? String,
                status == "unknown" && result["canAcknowledge"] == true)
        }
    }
}

internal data class PocketUpdateStatus(
    val loaded: Boolean = false, val auto: Boolean = true, val saving: Boolean = false,
    val checking: Boolean = false, val checked: Boolean = false, val checkFailed: Boolean = false,
    val rateLimited: Boolean = false, val skipped: String? = null,
    val current: InstalledPocket = InstalledPocket(), val offer: PocketRelease? = null, val published: String? = null,
    val task: UpdateTask = UpdateTask.Idle, val received: Long = 0, val total: Long? = null,
    val ready: File? = null, val issue: UpdateIssue? = null, val routes: UpdateRoutes = UpdateRoutes(),
    val route: UpdateRoute = UpdateRoute.System, val receipt: UpdateReceipt = UpdateReceipt(),
    val privilegedError: String? = null, val externalPrompt: Boolean = false, val reading: Boolean = false,
    val exporting: Boolean = false,
) {
    val busy get() = task == UpdateTask.Downloading || task == UpdateTask.Verifying ||
        task == UpdateTask.Installing || receipt.unresolved || externalPrompt || exporting
    val isSkipped get() = offer != null && skipped == offer.tag.drop(1)
    val percent get() = total?.takeIf { it > 0 }?.let { (received * 100 / it).coerceIn(0, 100) }
    val mayPrompt get() = auto && !checkFailed && offer != null && !isSkipped && !busy && !checking

    fun cancelled() = copy(task = UpdateTask.Idle, ready = null, received = 0, total = null, issue = null)

    fun canContinuePermission(requested: PocketRelease?) = requested != null && offer === requested &&
        ready != null && task == UpdateTask.Permission && route == UpdateRoute.System && !busy && !checking

    fun checked(next: PocketRelease?, date: String?): PocketUpdateStatus {
        val same = next != null && offer?.tag == next.tag && offer.apk == next.apk
        return copy(checking = false, checked = true, checkFailed = false, rateLimited = false, offer = next,
            published = date, ready = ready.takeIf { same }, issue = issue.takeIf { same },
            task = if (same) task else UpdateTask.Idle, privilegedError = privilegedError.takeIf { same },
            total = total.takeIf { same }, received = if (same) received else 0)
    }

    fun failed(problem: UpdateIssue): PocketUpdateStatus = copy(
        task = when (problem) {
            UpdateIssue.Cancelled, UpdateIssue.Unconfirmed -> UpdateTask.Ready
            UpdateIssue.Settings -> UpdateTask.Permission
            else -> UpdateTask.Failed
        }, issue = problem, ready = ready.takeUnless { problem.discard }, externalPrompt = false,
    )

    fun installResult(status: String, reason: String? = null): PocketUpdateStatus {
        val updated = copy(externalPrompt = false, privilegedError = reason, issue = null)
        when (reason) {
            "signatureMismatch" -> return updated.failed(UpdateIssue.Signature)
            "packageMismatch" -> return updated.failed(UpdateIssue.Package)
            "hashMismatch", "sizeMismatch", "versionMismatch" -> return updated.failed(UpdateIssue.Checksum)
            "notNewer" -> return updated.failed(UpdateIssue.Downgrade)
            "unsupportedAbi" -> return updated.failed(UpdateIssue.Incompatible)
            "invalidApk" -> return updated.failed(UpdateIssue.Invalid)
        }
        return when (status) {
            "handedOff" -> updated.copy(task = UpdateTask.Ready)
            "needsPermission" -> updated.copy(task = UpdateTask.Permission)
            "success" -> updated.copy(task = UpdateTask.Idle)
            "aborted" -> updated.failed(UpdateIssue.Cancelled)
            "signature" -> updated.failed(UpdateIssue.Signature)
            "downgrade" -> updated.failed(UpdateIssue.Downgrade)
            "incompatible" -> updated.failed(UpdateIssue.Incompatible)
            "storage" -> updated.failed(UpdateIssue.Space)
            "invalid" -> updated.failed(UpdateIssue.Invalid)
            "blocked" -> updated.failed(UpdateIssue.Blocked)
            else -> updated.failed(UpdateIssue.Install)
        }
    }
}

internal fun updateDue(now: Long, checked: Long?, attempted: Long?): Boolean {
    fun elapsed(since: Long?, hours: Int) = since == null || now < since || now - since >= hours * 3600000L
    return elapsed(checked, 24) && elapsed(attempted, 4)
}

/** A full package on disk needs only the staging copy. Leave the same 64 MiB margin as Flutter. */
internal fun updateSpace(size: Long, cached: Boolean) = size * (if (cached) 1 else 2) + 64L * 1024 * 1024

internal fun PocketRelease.cacheRecord(published: String?): String {
    val asset = JSONObject().put("name", apk.name).put("url", "$RELEASES/download/$tag/${apk.name}")
        .put("size", apk.size).put("sha256", apk.digest)
    return JSONObject().put("schema", 1).put("tag", tag).put("version", tag.drop(1))
        .put("notes", notes).put("publishedAt", published).put("page", "$RELEASES/tag/$tag")
        .put("assets", JSONObject().put("arm64", asset)).toString()
}

/** Apply the same public-channel tag, APK, URL and digest checks to the old Flutter manifest. */
internal fun cachedUpdate(raw: String): Pair<PocketRelease, String?> {
    require(raw.length <= 1024 * 1024)
    val data = JSONObject(raw)
    val tag = data.getString("tag")
    require(data.opt("schema") == 1 && data.opt("version") == tag.drop(1))
    val row = data.getJSONObject("assets").getJSONObject("arm64")
    val asset = JSONObject().put("name", row.getString("name")).put("size", row.get("size"))
        .put("browser_download_url", row.getString("url")).put("digest", "sha256:" + row.getString("sha256"))
    val release = PocketRelease.parse(JSONObject().put("draft", false).put("prerelease", false)
        .put("tag_name", tag).put("body", data.opt("notes")).put("assets", JSONArray().put(asset)))
    return release to (data.opt("publishedAt") as? String)
}

internal fun updateNotes(notes: String, language: String): String {
    val text = notes.replace("\r\n", "\n")
    val marks = Regex("""(?m)^#{2,3}[ \t]*(中文|English)[ \t]*$""").findAll(text).toList()
    val bodies = mutableMapOf<String, String>()
    marks.forEachIndexed { i, mark ->
        val body = text.substring(mark.range.last + 1, marks.getOrNull(i + 1)?.range?.first ?: text.length).trim()
        if (body.isNotBlank()) bodies[mark.groupValues[1]] = body
    }
    return (if (language.startsWith("zh")) null else bodies["English"]) ?: bodies["中文"] ?: text.trim()
}
