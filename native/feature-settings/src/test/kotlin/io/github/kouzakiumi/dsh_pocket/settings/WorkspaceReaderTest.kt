package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class WorkspaceReaderTest {
    @Test fun pathsStayInScopeAndNextWindowRequiresSameRevision(): Unit = runBlocking {
        val calls = mutableListOf<JsonObject>()
        val reader = WorkspaceReader(object : DshCarrier {
            override val kind = "fixture"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("unexpected follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls.add(args)
                assertEquals("chat-a", args["workspaceFileScopeId"]?.jsonPrimitive?.content)
                val response = when (endpoint) {
                    "workspaceFiles/list" -> """{"entries":[{"name":"a","type":"file"},{"name":"../b","type":"file"}]}"""
                    "workspaceFiles/read" -> """{"version":"new","text":"one\ntwo","lines":2,"eof":false}"""
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(response))
            }
        }, "chat-a")
        val root = reader.read(WorkspaceLocation()) as WorkspacePage.Folder
        assertEquals("a", root.children.single().name)
        assertEquals(".", calls.single()["path"]?.jsonPrimitive?.content)
        assertTrue(runCatching { reader.read(WorkspaceLocation("../file", 1)) }.isFailure)
        val page = reader.read(WorkspaceLocation("a", 1)) as WorkspacePage.TextPage
        assertEquals(3, page.next)
        assertEquals(1, calls.last()["range"]?.jsonObject?.get("offset")?.jsonPrimitive?.int)
        assertEquals(WorkspacePage.Changed, reader.read(WorkspaceLocation("a", 3, "old")))
        assertEquals(3, calls.size)
    }
}
