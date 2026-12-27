package io.github.kouzakiumi.dsh_pocket.settings

import android.content.Context
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request

internal data class CaptionFile(val name: String, val size: Long, val digest: String)
internal val captionFiles = listOf(
    CaptionFile("encoder-epoch-99-avg-1.int8.onnx", 181895032L,
        "8fa764187a261844f859d7143ebaa563af5d10adfece4c18a8f414c88cba2a9b"),
    CaptionFile("decoder-epoch-99-avg-1.int8.onnx", 13091040L,
        "1a70c593d71e53f023f5f55b0b4cfff5055abb786ee3992e5f63dc2e273cc4fa"),
    CaptionFile("joiner-epoch-99-avg-1.int8.onnx", 3228404L,
        "1ed689c5ed19dbaa725d9d191bb4822b5f4855a39e1ffd28cbc1f340d25b2ee0"),
    CaptionFile("tokens.txt", 56317L, "a8e0e4ec53810e433789b54a5c0134a7eaa2ffca595a6334d54c00da858841d3"),
)
private const val repository = "csukuangfj/sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20"
private const val revision = "98590b7ed6443e77b714204da2757d75e1a642f4"
private val sources = listOf("https://huggingface.co", "https://hf-mirror.com").map { "$it/$repository/resolve/$revision/" }
private val http by lazy {
    OkHttpClient.Builder().followSslRedirects(false).connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS).retryOnConnectionFailure(false).build()
}

internal val voiceTransferGate = Mutex()
internal class VoiceMirrorUnavailable : IOException()

/** Shared bounded, resumable transport. Each model owns its own cancellation handle. */
internal class VoiceAssetTransfer {
    @Volatile private var transfer: Call? = null
    fun cancel() { transfer?.cancel() }

    suspend fun fetch(file: CaptionFile, partial: File, urls: List<String>,
                      checkOwner: () -> Unit = {}, progress: (Long) -> Unit) {
        val job = currentCoroutineContext().job
        for (url in urls) {
            job.ensureActive()
            checkOwner()
            var offset = partial.length()
            val request = Request.Builder().url(url).header("Accept-Encoding", "identity")
            if (offset > 0) request.header("Range", "bytes=" + offset + "-")
            val call = http.newCall(request.build())
            transfer = call
            try {
                job.ensureActive()
                call.execute().use { response ->
                    when (response.code) {
                        200 -> offset = 0
                        206 -> {
                            val expected = "bytes " + offset + "-" + (file.size - 1) + "/" + file.size
                            if (response.header("Content-Range") != expected) throw IOException()
                        }
                        else -> throw IOException()
                    }
                    val input = checkNotNull(response.body).byteStream()
                    partial.outputStreamFor(offset).use { output ->
                        val buffer = ByteArray(65536)
                        var last = System.nanoTime()
                        while (true) {
                            job.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            checkOwner()
                            if (offset + n > file.size) throw IOException()
                            output.write(buffer, 0, n)
                            offset += n
                            val now = System.nanoTime()
                            if (now - last >= 250_000_000L) {
                                progress(offset)
                                last = now
                            }
                        }
                        if (offset != file.size) throw IOException()
                    }
                }
                return
            } catch (_: IOException) {
                job.ensureActive()
            } finally { transfer = null }
        }
        throw VoiceMirrorUnavailable()
    }

    private fun File.outputStreamFor(offset: Long) = java.nio.file.Files.newOutputStream(
        toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS, java.nio.file.StandardOpenOption.CREATE,
        if (offset > 0) java.nio.file.StandardOpenOption.APPEND else java.nio.file.StandardOpenOption.TRUNCATE_EXISTING,
    )

    suspend fun verify(file: CaptionFile, part: File): Boolean {
        if (part.length() != file.size) return false
        val digest = MessageDigest.getInstance("SHA-256")
        java.nio.file.Files.newInputStream(part.toPath(), java.nio.file.LinkOption.NOFOLLOW_LINKS).use { input ->
            val buffer = ByteArray(65536)
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == file.digest
    }
}

internal enum class CaptionPhase { Absent, Downloading, Verifying, Ready, Failed, Blocked, Removing }
internal data class CaptionStatus(val phase: CaptionPhase, val bytes: Long, val integrity: Boolean = false)

class VoiceCaptionPaths internal constructor(
    val encoder: String, val decoder: String, val joiner: String, val tokens: String, val passed: () -> Unit,
)

/** One verified store per application. Keep the Flutter path, resume partial files and honour
 * the crash guard across upgrades. Only these four assets and their own marks can be removed. */
internal class VoiceCaptionStore(
    private val root: File, private val files: List<CaptionFile> = captionFiles,
    private val mirrors: List<String> = sources,
) {
    private val directory = File(root, "speech/streaming-asr")
    private val trial = ".trial-ort-1.27.0."
    private val writing = Mutex()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private var writer: Job? = null
    private var reader: Job? = null
    private var deleting: Job? = null
    private val transport = VoiceAssetTransfer()
    val total = files.sumOf { it.size }
    val state = MutableStateFlow(CaptionStatus(CaptionPhase.Absent, 0))

    private fun local(name: String): File {
        val path = File(directory, name)
        check(path.canonicalFile == path && path.parentFile == directory)
        return path
    }

    private fun ready(file: CaptionFile) = local(file.name).let { it.isFile && it.length() == file.size }
    private fun part(file: CaptionFile) = local(file.name + ".part")
    private fun amount() = files.sumOf { if (ready(it)) it.size else part(it).length().coerceAtMost(it.size) }
    private fun mark(name: String) = RandomAccessFile(local(trial + name), "rw").use { it.fd.sync() }
    private fun drop(name: String) {
        val path = local(name)
        if (path.exists()) check(path.delete())
    }

    private fun inspect() {
        val complete = files.all(::ready)
        val blocked = complete && (local(trial + "bad").exists() || local(trial + "trying").exists() && reader == null)
        state.value = CaptionStatus(when {
            blocked -> CaptionPhase.Blocked
            complete -> CaptionPhase.Ready
            else -> CaptionPhase.Absent
        }, amount())
    }

    suspend fun refresh() = withContext(Dispatchers.IO) {
        if (writing.tryLock()) try { inspect() } finally { writing.unlock() }
    }

    @Synchronized
    fun download(): Job {
        deleting?.takeIf { it.isActive }?.let { return it }
        writer?.takeIf { it.isActive }?.let { return it }
        return scope.launch {
            writing.withLock {
                try {
                    check(directory.canonicalFile == directory && (directory.isDirectory || directory.mkdirs()))
                    var before = 0L
                    for (file in files) {
                        ensureActive()
                        if (!ready(file)) {
                            val partial = part(file)
                            if (partial.length() > file.size) drop(partial.name)
                            state.value = CaptionStatus(CaptionPhase.Downloading, before + partial.length())
                            if (partial.length() < file.size) voiceTransferGate.withLock {
                                transport.fetch(file, partial, mirrors.map { it + file.name }) { bytes ->
                                    state.value = CaptionStatus(CaptionPhase.Downloading, before + bytes)
                                }
                            }
                            state.value = CaptionStatus(CaptionPhase.Verifying, before + file.size)
                            if (!transport.verify(file, partial)) {
                                drop(partial.name)
                                state.value = CaptionStatus(CaptionPhase.Failed, amount(), integrity = true)
                                return@withLock
                            }
                            ensureActive()
                            check(partial.renameTo(local(file.name)))
                        }
                        before += file.size
                    }
                    inspect()
                } catch (_: Exception) {
                    state.value = CaptionStatus(if (isActive) CaptionPhase.Failed else CaptionPhase.Absent,
                        runCatching { amount() }.getOrDefault(0L))
                }
            }
        }.also { writer = it }
    }

    @Synchronized
    fun cancel() {
        writer?.cancel()
        transport.cancel()
    }

    @Synchronized
    fun remove(): Job {
        deleting?.takeIf { it.isActive }?.let { return it }
        val transfer = writer
        cancel()
        val owner = reader
        owner?.cancel()
        return scope.launch {
            // A cancelled writer releases the file lock before its Job has completed.
            // Finish both owners before deleting the model or reporting removal.
            transfer?.join()
            owner?.join()
            writing.withLock {
                state.value = CaptionStatus(CaptionPhase.Removing, amount())
                try {
                    for (file in files) {
                        drop(file.name)
                        drop(file.name + ".part")
                    }
                    for (suffix in listOf("bad", "ok", "trying")) drop(trial + suffix)
                    inspect()
                } catch (_: Exception) { state.value = CaptionStatus(CaptionPhase.Failed, 0L) }
            }
        }.also { deleting = it }
    }



    /** A cancelled decoder exits before the model can be removed. No second owner can consume
     * an old recording or treat another running decoder's startup mark as a crash. */
    suspend fun read(block: suspend (VoiceCaptionPaths) -> Unit) = withContext(Dispatchers.IO) {
        val mine = coroutineContext.job
        synchronized(this@VoiceCaptionStore) {
            if (deleting?.isActive == true || reader != null) return@withContext
            reader = mine
        }
        var proving = false
        try {
            val paths = writing.withLock {
                if (!files.all(::ready)) return@withContext
                if (local(trial + "bad").exists() || local(trial + "trying").exists()) {
                    mark("bad")
                    drop(trial + "trying")
                    inspect()
                    return@withContext
                }
                proving = !local(trial + "ok").exists()
                if (proving) mark("trying")
                files.map { local(it.name).path }
            }
            block(VoiceCaptionPaths(paths[0], paths[1], paths[2], paths[3]) {
                if (proving) {
                    mark("ok")
                    drop(trial + "trying")
                    proving = false
                }
            })
        } finally {
            if (proving) runCatching { drop(trial + "trying") }
            synchronized(this@VoiceCaptionStore) { if (reader === mine) reader = null }
        }
    }
}

private var store: VoiceCaptionStore? = null

@Synchronized
internal fun captionStore(context: Context): VoiceCaptionStore =
    store ?: VoiceCaptionStore(context.filesDir).also { store = it }

/** Called by the Android host's sole PCM decoder, off the microphone and UI threads. */
suspend fun withVoiceCaptionModel(context: Context, block: suspend (VoiceCaptionPaths) -> Unit) {
    captionStore(context).read(block)
}
