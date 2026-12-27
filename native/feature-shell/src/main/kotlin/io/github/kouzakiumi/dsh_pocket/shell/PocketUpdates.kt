package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.update.ApkInstaller
import java.io.File
import java.io.IOException
import java.lang.ref.WeakReference
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

private const val UPDATE_KEY = "update_public_apk_$POCKET_REPO"
private class Quota : IOException()

/** The resumed home shell owns this check. Upgraded installations may never have seen a welcome page. */
internal fun PocketUpdateStatus.automaticDue(now: Long, timestamp: (String) -> Long?): Boolean =
    loaded && auto && !busy && !saving && !checking &&
        updateDue(now, timestamp("${UPDATE_KEY}_last_checked"), timestamp("${UPDATE_KEY}_last_attempt"))

internal fun requireUpdateResponse(status: Int, remaining: String?, retryAfter: Boolean) {
    if (status == 429 || (status == 403 && (remaining == "0" || retryAfter))) throw Quota()
    if (status in 500..599) throw IOException("Update service unavailable")
    require(status == 200)
}

/** Only transport failures and quota exhaustion allow discovery. A malformed or rejected API
 * response never authorizes a second source. The redirect and its snapshot share eight seconds. */
internal suspend fun latestPocketRelease(
    current: InstalledPocket,
    metadata: suspend (String, Long) -> JSONObject,
    stableLocation: suspend (Long) -> String,
    elapsedMillis: () -> Long = { TimeUnit.NANOSECONDS.toMillis(System.nanoTime()) },
): Pair<PocketRelease, String?>? {
    fun parse(data: JSONObject) = PocketRelease.parse(data) to (data.opt("published_at") as? String)
    val release = try {
        parse(metadata("https://api.github.com/repos/$POCKET_REPO/releases/latest", 15_000))
    } catch (failure: IOException) {
        currentCoroutineContext().ensureActive()
        try {
            val deadline = elapsedMillis() + 8_000
            val location = stableLocation(8_000).replace("%2B", "+")
            currentCoroutineContext().ensureActive()
            require(location.startsWith("$RELEASES/tag/"))
            val tag = location.removePrefix("$RELEASES/tag/")
            require(validReleaseTag(tag))
            val remaining = deadline - elapsedMillis()
            require(remaining > 0)
            if (tag == "v$current") return null
            val snapshot = metadata("$RELEASES/download/metadata-$tag/pocket-release.json", remaining)
            currentCoroutineContext().ensureActive()
            require(elapsedMillis() < deadline)
            parse(snapshot).also { require(it.first.tag == tag && current.accepts(it.first)) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            throw failure
        }
    }
    return release.takeIf { current.accepts(it.first) }
}

/** Public ARM64 channel. An isolated check build can browse releases, but cannot replace Pocket. */
internal class PocketUpdates(
    private val app: Application, private val prefs: PrefsStore, private val scope: CoroutineScope,
) {
    private val installer = ApkInstaller(app)
    private val http by lazy {
        OkHttpClient.Builder().followSslRedirects(false).connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS).build()
    }
    private val cache get() = File(app.cacheDir, "updates")
    private val key = UPDATE_KEY
    private var job: Job? = null
    @Volatile private var requested: okhttp3.Call? = null
    val canUpdate = app is StandaloneChatHost && app.packageName == "io.github.kouzakiumi.dsh_pocket" &&
        File(app.applicationInfo.nativeLibraryDir.orEmpty()).name in setOf("arm64", "arm64-v8a")
    val state = MutableStateFlow(PocketUpdateStatus())
    private val host by lazy { if (canUpdate) (app as? PocketUpdateHost)?.pocketUpdateInstaller else null }
    @Volatile private var attempt = 0L
    private var permissionOffer: PocketRelease? = null

    @Suppress("DEPRECATION")
    private fun installed(): InstalledPocket {
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        return InstalledPocket(checkNotNull(info.versionName), ApkInstaller.versionCodeOf(info))
    }

    private val loading = scope.launch {
        val initial = withContext(Dispatchers.IO) {
            val current = runCatching { installed() }.getOrDefault(InstalledPocket())
            val cached = runCatching {
                if (canUpdate) prefs.string("${key}_latest")?.let(::cachedUpdate) else null
            }.getOrNull()?.takeIf { current.accepts(it.first) }
            val receipt = runCatching { host?.reconcile()?.let { UpdateReceipt.read(it, current) } }.getOrNull()
            PocketUpdateStatus(
                loaded = true, current = current, offer = cached?.first, published = cached?.second,
                auto = runCatching { prefs.boolean("update_auto_check") ?: true }.getOrDefault(false),
                skipped = runCatching { prefs.string("${key}_skipped_version") }.getOrNull(),
                receipt = receipt ?: UpdateReceipt(),
            )
        }
        state.value = initial
    }

    fun auto(enabled: Boolean, onFailure: () -> Unit) {
        val before = state.value
        if (!canUpdate || !before.loaded || before.saving) return
        state.update { it.copy(auto = enabled, saving = true) }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { prefs.putBoolean("update_auto_check", enabled) }.getOrDefault(false)
            }
            state.update { it.copy(auto = if (saved) enabled else before.auto, saving = false) }
            if (!saved) onFailure()
        }
    }

    fun skip(release: PocketRelease, onFailure: () -> Unit) {
        if (!canUpdate || state.value.offer !== release || state.value.busy || state.value.saving) return
        val version = release.tag.drop(1)
        state.update { it.copy(saving = true) }
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { prefs.putString("${key}_skipped_version", version) }.getOrDefault(false)
            }
            state.update { it.copy(skipped = if (saved) version else it.skipped, saving = false) }
            if (!saved) onFailure()
        }
    }

    suspend fun automatic(): Boolean {
        if (!canUpdate) return false
        loading.join()
        val due = withContext(Dispatchers.IO) {
            runCatching { state.value.automaticDue(System.currentTimeMillis(), prefs::long) }.getOrDefault(false)
        }
        if (!due || !state.value.auto || state.value.saving) return false
        val request = checkNow() ?: return false
        request.join()
        return job === request && !request.isCancelled && state.value.mayPrompt
    }

    private suspend fun <T> fetch(
        url: String, redirect: Boolean = true,
        timeoutMillis: Long = if (url.endsWith(".apk") || url.endsWith(".dshdelta")) 900_000 else 15_000,
        block: suspend (Response) -> T,
    ): T {
        val client = if (redirect) http else http.newBuilder().followRedirects(false).build()
        val call = client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build())
        call.timeout().timeout(timeoutMillis, TimeUnit.MILLISECONDS)
        requested = call
        return try {
            currentCoroutineContext().ensureActive()
            call.execute().use { response ->
                val target = response.request.url
                require(target.isHttps && (target.host == "github.com" || target.host == "api.github.com" ||
                    target.host.endsWith(".githubusercontent.com")))
                block(response)
            }
        } finally {
            requested = null
        }
    }

    private suspend fun metadata(url: String, timeoutMillis: Long = 15_000): JSONObject =
        fetch(url, timeoutMillis = timeoutMillis) { response ->
            requireUpdateResponse(response.code, response.header("X-RateLimit-Remaining"), response.header("Retry-After") != null)
            val source = checkNotNull(response.body).source()
            require(!source.request(512 * 1024 + 1L))
            JSONObject(source.readUtf8())
        }

    private suspend fun latest() = latestPocketRelease(installed(), ::metadata, stableLocation = { timeout ->
        fetch("$RELEASES/latest", redirect = false, timeoutMillis = timeout) { response ->
            require(response.code == 302)
            checkNotNull(response.header("Location"))
        }
    })

    fun checkNow(): Job? {
        if (!state.value.loaded || state.value.busy || job?.isActive == true) return null
        state.update { it.copy(checking = true, checkFailed = false, rateLimited = false) }
        return scope.launch {
            try {
                val offer = withContext(Dispatchers.IO) {
                    if (canUpdate) prefs.putLong("${key}_last_attempt", System.currentTimeMillis())
                    val result = latest()
                    if (canUpdate) {
                        if (result == null) prefs.remove("${key}_latest")
                        else prefs.putString("${key}_latest", result.first.cacheRecord(result.second))
                        prefs.putLong("${key}_last_checked", System.currentTimeMillis())
                    }
                    result
                }
                state.update { it.checked(offer?.first, offer?.second) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                // A failed refresh cannot discard a verified file or an older offer.
                state.update { it.copy(checking = false, checkFailed = true, rateLimited = e is Quota) }
            } finally {
                state.update { it.copy(checking = false) }
            }
        }.also { job = it }
    }

    private suspend fun download(tag: String, asset: UpdateAsset, out: File) {
        state.update { it.copy(received = 0, total = asset.size) }
        fetch("$RELEASES/download/$tag/${asset.name}") { response ->
            if (response.code != 200) throw UpdateFailure(UpdateIssue.Unavailable)
            val body = checkNotNull(response.body)
            if (body.contentLength() !in listOf(-1L, asset.size)) throw UpdateFailure(UpdateIssue.Checksum)
            val buffer = ByteArray(65536)
            var received = 0L
            var percent = -1L
            val stream = body.byteStream()
            out.outputStream().use { sink ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = stream.read(buffer)
                    if (count < 0) break
                    received += count
                    if (received > asset.size) throw UpdateFailure(UpdateIssue.Checksum)
                    try {
                        sink.write(buffer, 0, count)
                    } catch (_: IOException) {
                        throw UpdateFailure(UpdateIssue.Storage)
                    }
                    val next = received * 100 / asset.size
                    if (next != percent) {
                        percent = next
                        state.update { it.copy(received = received) }
                    }
                }
            }
            if (received != asset.size) throw UpdateFailure(UpdateIssue.Network)
        }
    }

    private suspend fun tryPatch(release: PocketRelease, out: File): Boolean {
        val version = release.tag.drop(1)
        if (runCatching { prefs.string("update_patch_failed") }.getOrNull() == version) return false
        val tag = "delta-${release.tag}"
        val patch = File(cache, "download.dshdelta")
        var matched = false
        return try {
            val entries = release.patches(metadata("$RELEASES/download/$tag/pocket-delta.json"))
            val base = File(app.applicationInfo.sourceDir)
            val hash = base.updateDigest()
            val asset = entries[hash] ?: return false
            matched = true
            download(tag, asset, patch)
            require(patch.updateDigest() == asset.digest)
            rebuildApk(base, hash, patch, out, release.apk)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            if (matched) runCatching { prefs.putString("update_patch_failed", version) }
            false
        } finally {
            patch.delete()
        }
    }

    private suspend fun verify(apk: File, release: PocketRelease, hashed: Boolean = false) {
        if (apk.canonicalFile.parentFile != cache.canonicalFile || !apk.isFile || apk.length() != release.apk.size ||
            (!hashed && apk.updateDigest() != release.apk.digest)) throw UpdateFailure(UpdateIssue.Checksum)
        val info = installer.inspect(apk)
        when {
            info["valid"] != true -> throw UpdateFailure(UpdateIssue.Invalid)
            info["samePackage"] != true -> throw UpdateFailure(UpdateIssue.Package)
            info["signatureMatches"] != true -> throw UpdateFailure(UpdateIssue.Signature)
            info["versionName"] != release.version || info["versionCode"] != release.code ->
                throw UpdateFailure(UpdateIssue.Checksum)
            !installed().accepts(release) -> throw UpdateFailure(UpdateIssue.Downgrade)
        }
    }

    private suspend fun verifyCached(apk: File, release: PocketRelease, hashed: Boolean = false) {
        try {
            verify(apk, release, hashed)
        } catch (e: UpdateFailure) {
            if (e.issue.discard && apk == File(cache, release.apk.name)) apk.delete()
            throw e
        }
    }

    fun prepare(release: PocketRelease) {
        if (!canUpdate || state.value.offer !== release || state.value.busy || job?.isActive == true) return
        state.update { it.copy(task = UpdateTask.Downloading, received = 0, total = release.apk.size, ready = null,
            issue = null, privilegedError = null, receipt = UpdateReceipt()) }
        job = scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    if (!cache.isDirectory && !cache.mkdirs()) throw UpdateFailure(UpdateIssue.Storage)
                    val output = File(cache, release.apk.name)
                    val cached = output.isFile && output.length() == release.apk.size && output.updateDigest() == release.apk.digest
                    if (cache.usableSpace < updateSpace(release.apk.size, cached)) throw UpdateFailure(UpdateIssue.Space)
                    if (cached) {
                        currentCoroutineContext().ensureActive()
                        state.update { it.copy(task = UpdateTask.Verifying) }
                        verifyCached(output, release, hashed = true)
                    } else {
                        val part = File(cache, "pocket.part.apk")
                        try {
                            val patched = tryPatch(release, part)
                            if (!patched) download(release.tag, release.apk, part)
                            currentCoroutineContext().ensureActive()
                            state.update { it.copy(task = UpdateTask.Verifying) }
                            verify(part, release, hashed = patched)
                            currentCoroutineContext().ensureActive()
                            if (!part.renameTo(output)) throw UpdateFailure(UpdateIssue.Storage)
                        } finally { part.delete() }
                    }
                    output
                }
                state.update { it.copy(ready = file, task = UpdateTask.Ready) }
                refreshRoutes()
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                val issue = when (e) {
                    is UpdateFailure -> e.issue
                    is java.io.FileNotFoundException -> UpdateIssue.Storage
                    is IOException -> UpdateIssue.Network
                    else -> UpdateIssue.Invalid
                }
                state.update { it.failed(issue) }
            } finally {
                if (!isActive) state.update { it.cancelled() }
            }
        }
    }

    fun cancel() {
        job?.cancel()
        requested?.cancel()
    }

    fun select(route: UpdateRoute) {
        state.update { if (it.busy || it.reading) it else it.copy(route = route, privilegedError = null) }
    }

    fun refreshRoutes() {
        val access = host ?: return
        if (state.value.reading || state.value.busy) return
        state.update { it.copy(reading = true) }
        scope.launch {
            val routes = withContext(Dispatchers.IO) {
                runCatching { UpdateRoutes.read(access.status()) }.getOrDefault(UpdateRoutes())
            }
            state.update { it.copy(reading = false, routes = routes) }
        }
    }

    fun requestPermission(context: Context) {
        val before = state.value
        if (!canUpdate || before.task != UpdateTask.Permission || before.route != UpdateRoute.System ||
            before.busy || before.ready == null || permissionOffer != null) return
        permissionOffer = before.offer ?: return
        if (!runCatching { installer.openInstallPermission(context) }.getOrDefault(false)) {
            permissionOffer = null
            state.update { it.failed(UpdateIssue.Settings) }
        }
    }

    fun authorize(activity: Activity) {
        val access = host ?: return
        if (state.value.busy || state.value.route != UpdateRoute.Shizuku || !state.value.routes.shizuku) return
        state.update { it.copy(externalPrompt = true) }
        scope.launch {
            val granted = awaitFocus(activity) && runCatching { access.authorize(activity) }.getOrDefault(false)
            state.update { it.copy(externalPrompt = false, privilegedError = if (granted) null else "permissionRequired") }
            refreshRoutes()
        }
    }

    // A Compose bottom sheet owns a dialog window. Return focus to the Activity before the
    // native confirmation checks it. No focus, no action.
    private suspend fun awaitFocus(activity: Activity): Boolean {
        repeat(20) {
            if (activity.isDestroyed || activity.isFinishing) return false
            if (activity.hasWindowFocus()) return true
            delay(25)
        }
        return false
    }

    private suspend fun receipt(result: Map<String, Any?>?, fallback: UpdateReceipt): Pair<UpdateReceipt, InstalledPocket> =
        withContext(Dispatchers.IO) {
            val current = runCatching { installed() }.getOrDefault(state.value.current)
            (result?.let { UpdateReceipt.read(it, current) } ?: fallback) to current
        }

    private fun publishReceipt(result: Pair<UpdateReceipt, InstalledPocket>) {
        val (receipt, current) = result
        state.update { previous ->
            val value = previous.copy(current = current, receipt = receipt, reading = false, externalPrompt = false)
            when {
                receipt.verified -> value.copy(task = UpdateTask.Idle, ready = null, issue = null,
                    offer = value.offer?.takeIf(current::accepts), privilegedError = null)
                receipt.status == "failed" -> value.failed(UpdateIssue.Install)
                value.task == UpdateTask.Installing || receipt.status == "none" ->
                    value.copy(task = if (value.ready != null) UpdateTask.Ready else UpdateTask.Idle)
                else -> value
            }
        }
    }

    fun reconcile(acknowledge: Activity? = null) {
        val access = host ?: return
        val before = state.value
        if (!before.receipt.unresolved || before.reading || before.externalPrompt ||
            (acknowledge != null && !before.receipt.canEnd)) return
        state.update { it.copy(reading = true, externalPrompt = acknowledge != null) }
        scope.launch {
            val owner = currentCoroutineContext()
            val focused = acknowledge == null || awaitFocus(acknowledge)
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (acknowledge != null && focused) access.acknowledge(acknowledge) { owner.isActive }
                    else access.reconcile()
                }.getOrNull()
            }
            val (next, current) = receipt(result, before.receipt)
            publishReceipt(before.receipt.refreshed(next, acknowledged = acknowledge != null && focused) to current)
        }
    }

    suspend fun resumed(activity: Activity) {
        loading.join()
        val now = state.value
        val requested = permissionOffer
        permissionOffer = null
        when {
            now.receipt.unresolved -> reconcile()
            now.canContinuePermission(requested) && requested != null -> {
                if (runCatching { installer.canRequestInstalls() }.getOrDefault(false))
                    install(activity, requested, "")
            }
            now.task == UpdateTask.Installing && now.route == UpdateRoute.System -> {
                val owner = attempt
                delay(3000)
                if (owner == attempt && state.value.task == UpdateTask.Installing) {
                    ++attempt
                    state.update { it.failed(UpdateIssue.Unconfirmed) }
                }
            }
            now.ready != null -> refreshRoutes()
        }
    }

    fun install(activity: Activity, release: PocketRelease, port: String, systemOnly: Boolean = false) {
        val before = state.value
        if (!canUpdate || before.busy || before.checking || before.reading || before.offer !== release ||
            before.issue?.browserOnly == true || job?.isActive == true || activity.isFinishing || activity.isDestroyed) return
        val file = before.ready ?: return
        val route = before.route
        if (!before.routes.accepts(route, port) || (systemOnly && route != UpdateRoute.System)) return
        val owner = ++attempt
        state.update { it.copy(task = UpdateTask.Installing, issue = null, privilegedError = null,
            receipt = UpdateReceipt(), externalPrompt = route != UpdateRoute.System) }
        job = scope.launch {
            val started = currentCoroutineContext()
            fun owns() = owner == attempt && started.isActive && state.value.offer === release && state.value.ready == file
            try {
                withContext(Dispatchers.IO) { verifyCached(file, release) }
                if (!owns()) return@launch
                if (activity.isFinishing || activity.isDestroyed) throw UpdateFailure(UpdateIssue.Cancelled)
                if (route == UpdateRoute.System) {
                    openSystem(activity, file, owner, systemOnly)
                    return@launch
                }
                val access = checkNotNull(host)
                if (!awaitFocus(activity)) throw UpdateFailure(UpdateIssue.Cancelled)
                val outcome = withContext(Dispatchers.IO) {
                    runCatching {
                        access.install(activity, file, release.apk.digest, release.code, route.name.lowercase(),
                            port.toIntOrNull(), ::owns)
                    }.getOrElse { mapOf("status" to "unknown", "outcomeUnknown" to true) }
                }
                if (!owns()) return@launch
                val status = outcome["status"] as? String ?: "unknown"
                if (status in setOf("unknown", "success") || outcome["outcomeUnknown"] == true ||
                    outcome["errorCode"] == "outcomeUnknown") {
                    val journal = withContext(Dispatchers.IO) { runCatching { access.reconcile() }.getOrNull() }
                    val read = receipt(journal?.takeUnless { it["state"] == "none" }, UpdateReceipt("unknown", "outcomeUnknown"))
                    if (owns()) publishReceipt(read)
                } else {
                    state.update { it.installResult(status, outcome["errorCode"] as? String) }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (owns()) state.update { it.failed((error as? UpdateFailure)?.issue ?: UpdateIssue.Install) }
            }
        }
    }

    private suspend fun openSystem(activity: Activity, file: File, owner: Long, systemOnly: Boolean) {
        // As in the Android UpdatePlugin: the user's default handler gets the APK. Handoff
        // provides no installation result. Only an absent handler falls back to a session.
        try {
            val uri = FileProvider.getUriForFile(activity, "${app.packageName}.files", file.canonicalFile)
            activity.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, APK_MIME)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            state.update { it.installResult("handedOff") }
            return
        } catch (_: SecurityException) {
            throw UpdateFailure(UpdateIssue.Blocked)
        } catch (_: ActivityNotFoundException) {
            if (systemOnly) throw UpdateFailure(UpdateIssue.Install)
        }
        if (!installer.canRequestInstalls()) {
            state.update { it.installResult("needsPermission") }
            return
        }
        val window = WeakReference(activity)
        val service = installer
        val model = WeakReference(this)
        withContext(Dispatchers.IO) {
            service.install(file, confirm = { intent ->
                val target = window.get()
                val active = model.get()
                if (target == null || target.isFinishing || target.isDestroyed || active == null ||
                    owner != active.attempt || !active.scope.isActive || active.state.value.task != UpdateTask.Installing) false
                else runCatching { target.startActivity(intent); true }.getOrDefault(false)
            }, onResult = { result ->
                model.get()?.let { active ->
                    active.scope.launch {
                        if (owner == active.attempt && active.state.value.task == UpdateTask.Installing) {
                            active.state.update { it.installResult(result["status"] as? String ?: "failure") }
                        }
                    }
                }
            })
        }
    }

    suspend fun export(release: PocketRelease): String? {
        val before = state.value
        val file = before.ready ?: return null
        if (!canUpdate || before.offer !== release || before.busy || before.checking) return null
        state.update { it.copy(exporting = true) }
        return try {
            withContext(Dispatchers.IO) {
                verifyCached(file, release)
                val path = app.publishDownload(file, APK_MIME) { state.value.offer === release && state.value.ready == file }
                if (path.endsWith(".apk")) path else path.removePrefix("Download/") + "/" + file.name
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: UpdateFailure) {
            state.update { it.failed(failure.issue) }
            null
        } catch (_: Exception) {
            null
        } finally {
            state.update { it.copy(exporting = false) }
        }
    }

    private companion object {
        const val APK_MIME = "application/vnd.android.package-archive"
    }
}
