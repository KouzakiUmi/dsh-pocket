package io.github.kouzakiumi.dsh_pocket.core.protocol

import java.util.Base64
import kotlinx.serialization.json.*
import okhttp3.MultipartReader
import okhttp3.Response

private const val METADATA_BYTES = 64 * 1024L
private val binaryEndpoints = setOf("workspaceFiles/readBytes", "officeKit/render", "officeToPdf/render")
private val fileEndpoints = binaryEndpoints + setOf(
    "workspaceFiles/list", "workspaceFiles/stat", "workspaceFiles/read", "workspaceFiles/search", "fileReferences/list",
)
private val formName = Regex("""(?:^|;)\s*name="([^"\r\n]{1,128})"(?:;|$)""", RegexOption.IGNORE_CASE)

internal fun isWorkspaceFileEndpoint(endpoint: String) = endpoint in fileEndpoints

/**
 * Same authenticated one-shot POST and rpcId check as other calls. Only the single
 * bytes attachment at result.value.data is valid here. Normalize to the base64
 * representation used by tunnels at the JSON carrier boundary.
 */
internal fun readWorkspaceFileResponse(response: Response, rpcId: String, endpoint: String): DshRpcResult {
    val body = response.body
    if (response.code != 200) {
        val detail = if (body == null || body.source().request(METADATA_BYTES + 1)) "" else body.string()
        throw DshHttpException(response.code, httpRpcStatusMessage(response.code, endpoint), detail)
    }
    if (body == null) invalidWorkspaceResponse()
    val type = body.contentType()
    val multipart = type?.type == "multipart" && type.subtype == "form-data"
    val byteLimit = when (endpoint) {
        "officeKit/render", "officeToPdf/render" -> WORKSPACE_PREVIEW_BYTES
        "workspaceFiles/readBytes" -> 2 * 1024 * 1024
        else -> 0
    }
    val max = when {
        multipart && endpoint !in binaryEndpoints -> invalidWorkspaceResponse()
        multipart -> byteLimit + 2 * METADATA_BYTES
        byteLimit > 0 -> 4L * ((byteLimit + 2) / 3) + METADATA_BYTES
        endpoint == "workspaceFiles/stat" -> METADATA_BYTES
        else -> 4L * 1024 * 1024
    }
    // Count the decompressed bytes even for chunked bodies. Never call string()
    // on an unbounded workspace response or decode an HTTP error as a file.
    if (body.contentLength() > max || body.source().request(max + 1)) {
        throw DshProtocolException("Oversized workspace response")
    }
    if (!multipart) return DshWire.decodeRpcResponse(body.string(), rpcId, endpoint)
    val boundary = type?.parameter("boundary") ?: invalidWorkspaceResponse()
    if (boundary.length !in 1..128 || boundary.any { it.code !in 32..126 }) invalidWorkspaceResponse()

    val fields = mutableMapOf<String, ByteArray>()
    try {
        MultipartReader(body.source(), boundary).use { reader ->
            while (true) {
                val part = reader.nextPart() ?: break
                part.use {
                    val disposition = it.headers["Content-Disposition"] ?: invalidWorkspaceResponse()
                    val name = formName.find(disposition)?.groupValues?.get(1) ?: invalidWorkspaceResponse()
                    val limit = if (name == "metadata") METADATA_BYTES else byteLimit.toLong()
                    if (fields.size >= 2 || name in fields || it.body.request(limit + 1)) invalidWorkspaceResponse()
                    fields[name] = it.body.readByteArray()
                }
            }
        }
    } catch (failure: DshProtocolException) {
        throw failure
    } catch (_: Exception) {
        invalidWorkspaceResponse()
    }
    val metadata = fields.remove("metadata")?.decodeToString() ?: invalidWorkspaceResponse()
    val result = DshWire.decodeRpcResponse(metadata, rpcId, endpoint) as? DshRpcResult.Ok ?: invalidWorkspaceResponse()
    val value = result.value as? JsonObject ?: invalidWorkspaceResponse()
    val envelope = Json.parseToJsonElement(metadata).jsonObject
    val attachment = (envelope["attachments"] as? JsonArray)?.singleOrNull() as? JsonObject
        ?: invalidWorkspaceResponse()
    val part = (attachment["part"] as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: invalidWorkspaceResponse()
    if (attachment["codec"] != JsonPrimitive("bytes") ||
        attachment["path"] != JsonArray(listOf(JsonPrimitive("data"))) ||
        value["data"] != JsonNull || fields.size != 1
    ) invalidWorkspaceResponse()
    val bytes = fields[part] ?: invalidWorkspaceResponse()
    return DshRpcResult.Ok(JsonObject(value + ("data" to JsonPrimitive(Base64.getEncoder().encodeToString(bytes)))))
}

private fun invalidWorkspaceResponse(): Nothing = throw DshProtocolException("Malformed workspace response")
