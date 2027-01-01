package io.github.kouzakiumi.dsh_pocket.core.protocol

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*

data class ExecHost(val handle: String, val displayName: String)
data class ExecHostConnectItem(val stage: String? = null, val line: String? = null)
data class ExecHostDirectory(val name: String, val path: String, val hidden: Boolean = false)
data class ExecHostDirectoryLevel(val path: String, val root: String?, val home: String?, val crumbs: List<DirectoryEntry>, val directories: List<ExecHostDirectory>, val truncated: Boolean)

private const val WATCH = "execHostOption/watchHosts"
private const val CONNECT = "execHostOption/connect"
private const val LIST = "execHostOption/listDirectories"
private const val CREATE = "execHostOption/createWorkspace"
private suspend fun DshCarrier.stream(endpoint: String, args: JsonObject): Flow<JsonObject> = flow {
    if (!allowsEndpoint(endpoint)) return@flow
    val id = newRpcId(); val frames = Channel<JsonObject>(Channel.UNLIMITED); val link = openLink()
    try {
        link.start({ row -> if (row["streamId"] == JsonPrimitive(id)) frames.trySend(row) }, { cause, _ -> frames.close(cause) })
        link.open(id, endpoint, buildJsonObject { put("args", args) })
        for (row in frames) when (row["type"]) {
            JsonPrimitive("item") -> emit(row["value"] as? JsonObject ?: throw DshProtocolException("Invalid exec host item"))
            JsonPrimitive("end") -> break
            JsonPrimitive("error") -> { val e=row["error"] as? JsonObject; throw DshRemoteException(e?.stringValue("code") ?: "unknown", e?.stringValue("message") ?: endpoint) }
            else -> throw DshProtocolException("Unexpected $endpoint frame")
        }
    } finally { frames.cancel(); withContext(NonCancellable) { runCatching { link.cancel(id) }; runCatching { link.close() } } }
}

fun DshCarrier.watchExecHosts(): Flow<List<ExecHost>> = flow {
    if (!allowsEndpoint(WATCH)) return@flow
    stream(WATCH, buildJsonObject {}).collect { value ->
        val rows = (value["hosts"] as? JsonArray).orEmpty().mapNotNull { row ->
            val o=row as? JsonObject ?: return@mapNotNull null
            val h=o.stringValue("handle") ?: return@mapNotNull null
            ExecHost(h, o.stringValue("displayName")?.ifBlank { h } ?: h)
        }; emit(rows)
    }
}

fun DshCarrier.connectExecHost(handle: String): Flow<ExecHostConnectItem> = flow { stream(CONNECT, buildJsonObject { put("handle", handle) }).collect { v -> when(v.stringValue("kind")) { "stage" -> emit(ExecHostConnectItem(stage=v.stringValue("stage"))); "log" -> emit(ExecHostConnectItem(line=v.stringValue("line"))); else -> throw DshProtocolException("Invalid connect item") } } }

suspend fun DshCarrier.listExecHostDirectories(handle: String, path: String? = null): ExecHostDirectoryLevel {
    val args=buildJsonObject { put("handle", handle); if(path!=null) put("path",path) }
    val result=call(LIST, args)
    if (result is DshRpcResult.Error) throw result.error
    val o=(result as? DshRpcResult.Ok)?.value as? JsonObject ?: throw DshProtocolException("Invalid exec host directories")
    fun text(k:String)= (o[k] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) }
    fun path(k:String)=text(k)?.takeIf(::isAbsoluteHostDirectory) ?: throw DshProtocolException("Invalid exec host $k")
    fun entries(k:String):List<ExecHostDirectory>{ val a=o[k] as? JsonArray ?: throw DshProtocolException("Invalid exec host $k"); return a.mapNotNull { x -> val e=x as? JsonObject ?: return@mapNotNull null; val p=e.stringValue("path")?.takeIf(::isAbsoluteHostDirectory) ?: return@mapNotNull null; val n=e.stringValue("name")?.takeIf{it.isNotBlank()&&it.none(Char::isISOControl)} ?: return@mapNotNull null; ExecHostDirectory(n,p,e["hidden"]==JsonPrimitive(true)||n.startsWith('.')) } }
    val current=path("path"); val root=path("root"); val home=path("home"); val dirs=entries("directories"); val rawCrumbs=entries("crumbs")
    return ExecHostDirectoryLevel(current,root,home,rawCrumbs.map{DirectoryEntry(it.name,it.path,it.hidden)}.ifEmpty{listOf(DirectoryEntry(current,current))},dirs, (o["truncated"]==JsonPrimitive(true)) || dirs.size>2000)
}

suspend fun DshCarrier.createExecHostWorkspace(handle:String,cwd:String):String {
    val r=call(CREATE, buildJsonObject { put("handle",handle);put("cwd",cwd) })
    if (r is DshRpcResult.Error) throw r.error
    val path=((r as? DshRpcResult.Ok)?.value as? JsonObject)?.get("path")?.let { (it as? JsonPrimitive)?.contentOrNull }?.takeIf { it.isNotBlank() } ?: throw DshProtocolException("Invalid workspace path")
    return path
}

private fun JsonObject.stringValue(key:String)= (this[key] as? JsonPrimitive)?.contentOrNull
