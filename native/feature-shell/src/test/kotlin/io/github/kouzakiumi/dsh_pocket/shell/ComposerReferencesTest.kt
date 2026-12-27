package io.github.kouzakiumi.dsh_pocket.shell

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import io.github.kouzakiumi.dsh_pocket.nativeclient.NoticeChatItem
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandAction
import io.github.kouzakiumi.dsh_pocket.nativeclient.SessionCommandNotice
import io.github.kouzakiumi.dsh_pocket.nativeclient.UserChatItem
import java.lang.reflect.Proxy
import java.time.Instant
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.time.Duration

class ComposerReferencesTest {
    private val s = L10n.forTag("en")
    @Test fun concurrentCommandsUseOnlyTheirReceiptsAndHideOnlyTheInitialPermission() {
        val message = UserChatItem(5, 0L, "normal", emptyList(), emptyList())
        val replies = listOf(
            commandNotice("/plan off", SessionCommandResult("mine", false, "failed"), "missing"),
            commandNotice("/unknown", SessionCommandResult(null, false, null), "missing"),
        )
        val durable = listOf(
            SessionCommandNotice("init", "permission", " auto", 1),
            SessionCommandNotice("user", "permission", " auto", 2),
            SessionCommandNotice("other", "plan", " off", 3),
            SessionCommandNotice("mine", "plan", " off", 6),
        )
        val result = commandTimeline(listOf(message), durable, replies, setOf("init", "other"))
        assertSame(message, result[2])
        val commands = result.filterIsInstance<NoticeChatItem>().map { checkNotNull(it.command) }
        assertEquals(listOf("user", "other", "mine", replies.last().id), commands.map { it.id })
        assertFalse(commands[1].done)
        assertTrue(commands[2].done)
        assertFalse(commands[2].success)
        assertEquals("failed", commands[2].text)
        assertEquals("missing", commands[3].text)
        assertNull(commands[3].seq)
        val terminal = durable.last().copy(done = true, success = true, text = "durable")
        val settled = commandTimeline(emptyList(), listOf(terminal), replies.take(1), emptySet())
        assertEquals(terminal, (settled.single() as NoticeChatItem).command)
        val tracked = terminal.copy(tracked = true, name = "compact", seq = null, text = "tracked")
        val concurrent = commandTimeline(emptyList(), listOf(terminal), listOf(tracked), emptySet())
        assertEquals(listOf(terminal, tracked), concurrent.map { (it as NoticeChatItem).command })
        assertEquals(2, concurrent.map { it.key }.distinct().size)
        val active = tracked.copy(done = false, action = SessionCommandAction("Cancel") { fail() })
        val offline = commandTimeline(emptyList(), listOf(terminal), listOf(active), emptySet(), "offline")
        assertEquals(terminal, (offline.first() as NoticeChatItem).command)
        val unknown = checkNotNull((offline.last() as NoticeChatItem).command)
        assertEquals("offline", unknown.text)
        assertTrue(unknown.neutral && unknown.done)
        assertNull(unknown.action)
    }

    @Test fun queryRespectsCursorQuotesPunctuationAndWireBoundaries() {
        assertNull(referenceQuery("a@b", 3))
        assertNull(referenceQuery("hi @abc，", 8))
        assertEquals(ReferenceQuery(2, 5, "ab", false), referenceQuery("说，@abc", 5))
        assertEquals(ReferenceQuery(2, 7, "a b", true), referenceQuery("x\n@\"a b", 7))
        assertEquals("@\"one two/", fileReference("one two", true, false))
        assertEquals("@\"a，b\"", fileReference("a，b", false, false))
        assertNull(fileReference("a\"b", false, false))
        assertNull(fileReference("a\nb", false, true))
        val wire = conversationReference("id", "foo]bar")
        assertEquals("@[foo\\]bar](dsh-session:ImlkIg)", wire)
        assertNull(referenceQuery(wire, wire.length))
    }

    @Test fun slashCommandsRespectDefinitionOrderAndSkillsLoseDuplicates() {
        val host = Json.parseToJsonElement("""[
            {"name":"plugin","description":"plug","input":{}},
            {"name":"export","description":"override"},
            {"name":"compact"},{"name":"goal","input":{"hint":"set"}},
            {"name":"feedback","definitionId":"another","description":"override"}
        ]""")
        val skills = Json.parseToJsonElement("""{"skills":[{"name":"model"},{"name":"plugin"},{"name":"plan-a"}]}""")
        val commands = mergeCommands(s, host, skills)
        assertEquals(listOf("new","model","compact","goal","feedback","export","terminal","features","plugin","plan-a"),
            commands.map { it.name })
        assertEquals(s.stateCommandGoalHint, commands.first { it.name == "goal" }.hint)
        assertTrue(commands.first { it.name == "export" }.app)
        assertTrue(commands.last().skill)
        assertEquals("override", commands.first { it.name == "feedback" }.description)
        assertEquals("compact", resolveCommand(commands, "cmpct")?.name)
        assertNull(resolveCommand(commands, "cmpct literal"))
        assertEquals("plugin", resolveCommand(commands, "plugin text")?.name)
    }

    @Test fun candidatesRespectParentArchiveCwdAndNewSessionBoundaries() = runBlocking {
        val calls = mutableListOf<String>()
        val host = object : DshCarrier {
            override val kind = "test"
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("no additional follow")
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                calls += endpoint
                assertEquals("s", args["agentId"]?.jsonPrimitive?.content)
                val rows = when (endpoint) {
                    "fileReferences/list" -> """[{"path":"old"},{"path":"new","kind":"directory"}]"""
                    "sessionReferenceResolver/candidates" -> """[
                        {"sessionId":"child","mention":"@child"},{"sessionId":"archived","mention":"@archived"},
                        {"sessionId":"foreign","mention":"@foreign"},{"sessionId":"other","mention":"@other"}
                    ]"""
                    else -> error(endpoint)
                }
                return DshRpcResult.Ok(Json.parseToJsonElement(rows))
            }
        }
        val saved = mutableMapOf<String, String>()
        val store = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(PrefsStore::class.java)) { _, method, args ->
            when (method.name) {
                "string" -> saved[args[0]]
                "putString" -> { saved[args[0] as String] = args[1] as String; true }
                else -> error(method.name)
            }
        } as PrefsStore
        fun row(id: String, parent: String? = null) = SessionSummary(id, Instant.now(), false, false, true,
            cwd = "/project", parentSessionId = parent, origin = if (parent != null) "subagent" else null)
        val rows = listOf(row("s"), row("other"), row("child", "s"), row("foreign", "other"), row("archived"))
        val q = ReferenceQuery(0, 1, "", false)
        val visible = setOf("s", "other")
        val fresh = ReferenceSource(host, null, store).query(q, rows, visible, s)
        assertEquals(setOf("s:s", "s:other"), fresh.flatMap { it.items }.map { it.key }.toSet())
        assertTrue(calls.isEmpty())
        val source = ReferenceSource(host, "s", store)
        store.rememberReference(Candidate("f:new", ReferenceKind.Folder, "new/", "@new/"), "s", "/project")
        val result = source.query(q, rows, visible, s)
        assertEquals(s.chatRecent, result.first().heading)
        assertEquals(listOf("f:new","f:old","s:child","s:other"), result.flatMap { it.items }.map { it.key })
        val onlyFiles = source.query(ReferenceQuery(0, 3, "x/", false), rows, visible, s)
        assertTrue(onlyFiles.flatMap { it.items }.all { it.key.startsWith("f:") })
        assertEquals(1, calls.count { it == "sessionReferenceResolver/candidates" })
    }
}
