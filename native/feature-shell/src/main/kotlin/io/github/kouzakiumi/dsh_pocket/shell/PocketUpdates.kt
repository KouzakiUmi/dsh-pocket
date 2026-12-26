package io.github.kouzakiumi.dsh_pocket.shell

import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import io.github.kouzakiumi.dsh_pocket.core.design.*
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.update.ApkInstaller
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject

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
    private val key = "update_public_apk_$POCKET_REPO"
    private var job: Job? = null
    @Volatile private var requested: okhttp3.Call? = null
    val canUpdate = app is StandaloneChatHost && app.packageName == "io.github.kouzakiumi.dsh_pocket" &&
        File(app.applicationInfo.nativeLibraryDir.orEmpty()).name in setOf("arm64", "arm64-v8a")
    val state = MutableStateFlow(Status())

    data class Status(
        val auto: Boolean = true,
        val checking: Boolean = false,
        val checked: Boolean = false,
        val offer: PocketRelease? = null,
        val progress: Float? = null,
        val ready: File? = null,
        val failed: Boolean = false,
        val rateLimited: Boolean = false,
    )

    init {
        if (canUpdate) scope.launch {
            val (auto, due) = withContext(Dispatchers.IO) {
                val now = System.currentTimeMillis()
                fun elapsed(field: String, hours: Int): Boolean {
                    val since = prefs.long("${key}_$field") ?: return true
                    return now < since || now - since >= hours * 3600000L
                }
                runCatching {
                    (prefs.boolean("update_auto_check") ?: true) to
                        (elapsed("last_checked", 24) && elapsed("last_attempt", 4) &&
                            prefs.boolean("onboarding_welcome_seen") == true)
                }.getOrDefault(false to false)
            }
            state.value = state.value.copy(auto = auto)
            if (auto && due) checkNow(automatic = true)
        }
    }

    fun auto(enabled: Boolean) {
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching { prefs.putBoolean("update_auto_check", enabled) }.getOrDefault(false)
            }
            if (saved) state.value = state.value.copy(auto = enabled)
            else state.value = state.value.copy(failed = true)
        }
    }

    private suspend fun <T> fetch(url: String, redirect: Boolean = true, block: suspend (Response) -> T): T {
        val client = if (redirect) http else http.newBuilder().followRedirects(false).build()
        val call = client.newCall(Request.Builder().url(url).header("Cache-Control", "no-cache").build())
        call.timeout().timeout(if (url.endsWith(".apk") || url.endsWith(".dshdelta")) 900L else 15L, TimeUnit.SECONDS)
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

    private suspend fun metadata(url: String): JSONObject = fetch(url) { response ->
        if (response.code == 403 || response.code == 429) throw Quota()
        require(response.code == 200)
        val source = checkNotNull(response.body).source()
        require(!source.request(512 * 1024 + 1L))
        JSONObject(source.readUtf8())
    }

    private class Quota : IOException()

    private suspend fun latest(): PocketRelease? {
        @Suppress("DEPRECATION")
        val info = app.packageManager.getPackageInfo(app.packageName, 0)
        val name = checkNotNull(info.versionName)
        val build = ApkInstaller.versionCodeOf(info)
        val release = try {
            PocketRelease.parse(metadata("https://api.github.com/repos/$POCKET_REPO/releases/latest"))
        } catch (limit: Quota) {
            // A redirect identifies a stable tag, never an APK. The bound snapshot must
            // still establish the canonical asset, checksum and version for that tag.
            try {
                val tag = fetch("$RELEASES/latest", redirect = false) { response ->
                    require(response.code == 302)
                    val location = checkNotNull(response.header("Location")).replace("%2B", "+")
                    require(location.startsWith("$RELEASES/tag/"))
                    location.removePrefix("$RELEASES/tag/").also { require(validReleaseTag(it)) }
                }
                if (tag == "v$name+$build") return null
                PocketRelease.parse(metadata("$RELEASES/download/metadata-$tag/pocket-release.json"))
                    .also { require(it.tag == tag) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                throw limit
            }
        }
        return release.takeIf { it.newer(name, build) && it.code > build }
    }

    fun checkNow(automatic: Boolean = false) {
        if (job?.isActive == true) return
        state.value = Status(auto = state.value.auto, checking = true)
        job = scope.launch {
            try {
                val offer = withContext(Dispatchers.IO) {
                    if (canUpdate) prefs.putLong("${key}_last_attempt", System.currentTimeMillis())
                    val result = latest()
                    if (canUpdate) prefs.putLong("${key}_last_checked", System.currentTimeMillis())
                    result
                }
                state.value = state.value.copy(checked = true, offer = offer.takeIf { !automatic || state.value.auto })
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                state.value = state.value.copy(failed = true, rateLimited = e is Quota)
            } finally {
                state.value = state.value.copy(checking = false)
            }
        }
    }

    private suspend fun download(tag: String, asset: UpdateAsset, out: File) {
        fetch("$RELEASES/download/$tag/${asset.name}") { response ->
            require(response.code == 200)
            val body = checkNotNull(response.body)
            require(body.contentLength() == -1L || body.contentLength() == asset.size)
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
                    require(received <= asset.size)
                    sink.write(buffer, 0, count)
                    val next = received * 100 / asset.size
                    if (next != percent) {
                        percent = next
                        state.value = state.value.copy(progress = next / 100f)
                    }
                }
            }
            require(received == asset.size)
        }
    }

    private suspend fun tryPatch(release: PocketRelease, out: File): Boolean {
        val tag = "delta-${release.tag}"
        val patch = File(cache, "download.dshdelta")
        return try {
            val entries = release.patches(metadata("$RELEASES/download/$tag/pocket-delta.json"))
            val base = File(app.applicationInfo.sourceDir)
            val hash = base.updateDigest()
            val asset = entries[hash] ?: return false
            download(tag, asset, patch)
            require(patch.updateDigest() == asset.digest)
            rebuildApk(base, hash, patch, out, release.apk)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            currentCoroutineContext().ensureActive()
            false
        } finally {
            patch.delete()
        }
    }

    private suspend fun verify(apk: File, release: PocketRelease, hashed: Boolean = false) {
        require(apk.parentFile == cache && apk.isFile && apk.length() == release.apk.size)
        if (!hashed) require(apk.updateDigest() == release.apk.digest)
        val info = installer.inspect(apk)
        require(info["valid"] == true && info["samePackage"] == true && info["signatureMatches"] == true &&
            info["versionName"] == release.version && info["versionCode"] == release.code)
    }

    fun prepare(release: PocketRelease) {
        if (!canUpdate || state.value.offer !== release || job?.isActive == true) return
        state.value = state.value.copy(progress = 0f, failed = false, ready = null)
        job = scope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    check(cache.isDirectory || cache.mkdirs())
                    val output = File(cache, release.apk.name)
                    if (!output.isFile || output.length() != release.apk.size || output.updateDigest() != release.apk.digest) {
                        require(cache.usableSpace > release.apk.size)
                        val part = File(cache, "pocket.part.apk")
                        try {
                            val patched = tryPatch(release, part)
                            if (!patched) download(release.tag, release.apk, part)
                            verify(part, release, hashed = patched)
                            check(part.renameTo(output))
                        } finally { part.delete() }
                    } else verify(output, release, hashed = true)
                    output
                }
                state.value = state.value.copy(ready = file)
            } catch (e: Exception) {
                currentCoroutineContext().ensureActive()
                state.value = state.value.copy(failed = true)
            } finally {
                state.value = state.value.copy(progress = null)
            }
        }
    }

    fun cancel() {
        job?.cancel()
        requested?.cancel()
    }

    suspend fun openInstaller(context: Context, release: PocketRelease, apk: File) {
        check(canUpdate && release === state.value.offer && apk == state.value.ready)
        if (!installer.canRequestInstalls()) {
            check(installer.openInstallPermission(context))
            return
        }
        withContext(Dispatchers.IO) { verify(apk, release) }
        check(release === state.value.offer && apk == state.value.ready)
        val uri = FileProvider.getUriForFile(context, "${app.packageName}.files", apk)
        context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}

@Composable
internal fun UpdateRows(updates: PocketUpdates, strings: L10n) {
    val state by updates.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val offer = state.offer
    val file = state.ready
    val busy = state.checking || state.progress != null
    var opening by remember { mutableStateOf(false) }
    var failed by remember(offer) { mutableStateOf(false) }
    DshSettingsSection(title = strings.updateCheck) {
        if (updates.canUpdate) DshSettingsSwitchRow(strings.updateAutoCheck, state.auto, updates::auto,
            subtitle = strings.updateAutoCheckDaily, enabled = !busy)
        if (state.checking) LinearProgressIndicator()
        state.progress?.let { progress ->
            LinearProgressIndicator(progress = { progress })
            DshSettingsRow(strings.updateCancelDownload, onClick = updates::cancel)
        }
        val status = when {
            state.rateLimited -> strings.updateRateLimited
            state.failed -> strings.updateCheckUnavailable
            failed -> strings.updateSystemInstallerFailed
            offer != null -> strings.updateTileNewVersion(offer.version)
            state.checked -> strings.updateUpToDate
            else -> null
        }
        DshSettingsRow(strings.updateCheck, subtitle = status, enabled = !busy && !opening, onClick = { updates.checkNow() })
        if (offer != null) {
            DshSettingsRow(strings.updateReleaseNotes, subtitle = offer.notes.take(3000).ifBlank { strings.updateNoReleaseNotes })
            if (updates.canUpdate && file == null) DshSettingsRow(strings.updateUpdateNow,
                subtitle = Formatter.formatFileSize(context, offer.apk.size), enabled = !busy, onClick = { updates.prepare(offer) })
            if (updates.canUpdate && file != null) DshSettingsRow(strings.updateInstallWithSystem,
                subtitle = strings.updateInstallKeepsData, enabled = !opening && !busy, onClick = {
                    opening = true
                    scope.launch {
                        try {
                            updates.openInstaller(context, offer, file)
                        } catch (cancelled: CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            failed = true
                        } finally {
                            opening = false
                        }
                    }
                })
        }
        DshSettingsRow(strings.updateOpenReleasePage, onClick = {
            val page = if (offer == null) "$RELEASES/latest" else "$RELEASES/tag/${offer.tag}"
            failed = runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(page))) }.isFailure
        })
    }
}
