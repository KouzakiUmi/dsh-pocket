package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import okio.BufferedSource

data class WorkspaceImportLimits(val maxUploadBytes: Long, val maxSessions: Long, val account: Boolean)

sealed interface WorkspaceImportStep {
    data class Export(val state: String) : WorkspaceImportStep
    data class Download(val received: Long, val total: Long?) : WorkspaceImportStep
    data class Write(val done: Long, val total: Long) : WorkspaceImportStep
}

sealed interface WorkspaceImportResult {
    data class Failure(val reason: String) : WorkspaceImportResult
    data class Done(
        val workspaceId: String,
        val workspacePath: String,
        val sessionIds: List<String>,
        val conversationCount: Long,
        val omittedByLimit: Long,
        val skipped: List<Skip>,
        val reusedExportAt: Long?,
    ) : WorkspaceImportResult

    data class Skip(val conversationId: String, val title: String?, val reason: String)
}

class WorkspaceImportInterrupted : IOException("Missing DeepSeek import outcome")

/** A successful limits probe grants exactly this login access to the two direct HTTP routes.
 * No account credentials leave the Host. Each invocation is an explicit, non-replayable write. */
class WorkspaceImport private constructor(private val http: HttpWsCarrier, val limits: WorkspaceImportLimits) {
    companion object {
        suspend fun probe(carrier: DshCarrier): WorkspaceImport? {
            if (carrier !is HttpWsCarrier) return null
            val data = when (val result = carrier.call("deepseekChatImport/limits")) {
                is DshRpcResult.Ok -> result.value as? JsonObject ?: invalidImport()
                is DshRpcResult.Error -> throw result.error
            }
            return WorkspaceImport(
                carrier, WorkspaceImportLimits(data.count("maxUploadBytes"), data.count("maxSessions"), data.flag("account")),
            )
        }
    }

    suspend fun run(
        workspaceId: String,
        appVersion: String,
        archive: File?,
        progress: suspend (WorkspaceImportStep) -> Unit,
    ): WorkspaceImportResult = withContext(Dispatchers.IO) {
        require(workspaceId.isNotBlank())
        val requestBody = if (archive == null) {
            require(limits.account)
            fun header(text: String) = text.filter { it.code in 32..126 }.take(64)
            buildJsonObject {
                put("workspaceId", workspaceId)
                putJsonObject("client") {
                    put("version", header(appVersion.substringBefore('+')))
                    put("locale", header(Locale.getDefault().toLanguageTag()).ifEmpty { "en" })
                    put("timezoneOffsetSeconds", TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 1000)
                }
            }.toString().toRequestBody("application/json".toMediaType())
        } else {
            require(archive.isFile && archive.length() <= limits.maxUploadBytes)
            archive.asRequestBody("application/octet-stream".toMediaType())
        }
        val body = object : RequestBody() {
            override fun isOneShot() = true
            override fun contentType() = requestBody.contentType()
            override fun contentLength() = requestBody.contentLength()
            override fun writeTo(sink: BufferedSink) = requestBody.writeTo(sink)
        }
        val call = http.workspaceImportCall(if (archive == null) null else workspaceId, body)
        val monitor = launch(start = CoroutineStart.UNDISPATCHED) {
            try { awaitCancellation() } finally { call.cancel() }
        }
        try {
            ensureActive()
            call.execute().use { response ->
                if (response.code != 200) throw DshHttpException(response.code, "DeepSeek import refused")
                val responseBody = response.body ?: invalidImport()
                val type = responseBody.contentType()
                if (type?.type != "application" || type.subtype != "x-ndjson") invalidImport()
                readImportOutcome(responseBody.source(), workspaceId, progress)
            }
        } catch (failure: IOException) {
            ensureActive()
            throw WorkspaceImportInterrupted()
        } finally {
            monitor.cancel()
        }
    }
}

private const val MAX_IMPORT_LINE = 8L * 1024 * 1024

/** A missing final newline is legal. An incomplete final object signals interruption.
 * Bound the decompressed line before allocating its String, including for chunked replies. */
internal suspend fun readImportOutcome(
    source: BufferedSource, workspace: String, progress: suspend (WorkspaceImportStep) -> Unit,
): WorkspaceImportResult {
    while (true) {
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val end = source.indexOf('\n'.code.toByte(), 0, MAX_IMPORT_LINE + 1)
        val text = if (end >= 0) {
            source.readUtf8(end).also { source.skip(1) }
        } else {
            if (source.request(MAX_IMPORT_LINE + 1)) invalidImport()
            if (source.exhausted()) throw WorkspaceImportInterrupted()
            source.readUtf8()
        }
        if (text.isBlank()) continue
        val raw = try {
            Json.parseToJsonElement(text)
        } catch (_: IllegalArgumentException) {
            if (end < 0) throw WorkspaceImportInterrupted()
            invalidImport()
        }
        val row = raw as? JsonObject ?: invalidImport()
        when (row.importField("type")) {
            "export" -> progress(WorkspaceImportStep.Export(row.importField("state")))
            "download" -> progress(WorkspaceImportStep.Download(row.count("received"), row.optionalCount("total")))
            "progress" -> progress(WorkspaceImportStep.Write(row.count("done"), row.count("total")))
            "outcome" -> {
                val result = row["outcome"] as? JsonObject ?: invalidImport()
                if (!result.flag("ok")) {
                    val error = result["error"] as? JsonObject ?: invalidImport()
                    error.importField("message") // Validate, never display potentially sensitive raw Host diagnostics.
                    return WorkspaceImportResult.Failure(error.importField("reason"))
                }
                val value = result["value"] as? JsonObject ?: invalidImport()
                if (value.importField("workspaceId") != workspace) invalidImport()
                val sessions = value["sessionIds"] as? JsonArray ?: invalidImport()
                val skipped = value["skipped"] as? JsonArray ?: invalidImport()
                return WorkspaceImportResult.Done(
                    workspace, value.importField("workspacePath"),
                    sessions.map { it.importText().takeIf(String::isNotBlank) ?: invalidImport() },
                    value.count("conversationCount"), value.count("omittedByLimit"),
                    skipped.map {
                        val entry = it as? JsonObject ?: invalidImport()
                        WorkspaceImportResult.Skip(
                            entry.importField("conversationId"),
                            entry["title"]?.takeUnless { title -> title == JsonNull }?.importText(),
                            entry.importField("reason"),
                        )
                    },
                    result.optionalCount("reusedExportAt"),
                )
            }
            else -> invalidImport()
        }
    }
}

private fun JsonElement.importText() = (this as? JsonPrimitive)?.takeIf { it.isString }?.content ?: invalidImport()
private fun JsonObject.importField(key: String) = this[key]?.importText() ?: invalidImport()
private fun JsonObject.flag(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }
    ?.booleanOrNull ?: invalidImport()
private fun JsonObject.count(key: String) = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }
    ?.content?.toLongOrNull()?.takeIf { it >= 0 } ?: invalidImport()
private fun JsonObject.optionalCount(key: String) = this[key]?.takeUnless { it == JsonNull }?.let { count(key) }
private fun invalidImport(): Nothing = throw DshProtocolException("Invalid DeepSeek import record")
