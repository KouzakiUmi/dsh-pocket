package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class PluginControlsTest {
    private val s = L10n.forTag("en")
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun replayedToolCardsUseTheirOwnByteTreeAndReadOnlyLimits() {
        val forecast = """{"type":"stack","title":"Tokyo","children":[{"type":"metric","label":"High","value":"21°"}]}"""
        assertEquals("Tokyo", pluginToolCard(org.json.JSONObject(forecast), s)?.title)
        assertEquals("Tokyo", pluginToolCard(json(forecast), s)?.title)
        val text = mapOf("type" to "text", "text" to "forecast")
        fun stack(children: List<Any>) = mapOf("type" to "stack", "children" to children)
        assertNotNull(pluginToolCard(text, s))
        assertNull(pluginToolCard("{}", s))
        assertNull(pluginToolCard(text + ("type" to "gauge"), s))
        assertNull(pluginToolCard(text + ("v" to 3), s))
        assertNull(pluginToolCard(text + ("text" to "字".repeat(3000)), s))
        assertNull(pluginToolCard(text + ("type" to "confirm") + ("id" to "execute"), s))
        assertNull(pluginToolCard(stack(List(17) { text }), s))
        assertNull(pluginToolCard(stack(List(4) { stack(List(10) { text }) }), s))
        assertNull(pluginToolCard((1..6).fold<Int, Any>(text) { raw, _ -> stack(listOf(raw)) }, s))
        val cycle = mutableMapOf<String, Any>("type" to "text")
        cycle["text"] = cycle
        assertNull(pluginToolCard(cycle, s))
    }

    @Test fun imageSourcesStayInTheOwningPackageAndRejectUnboundedPictures(): Unit = runBlocking {
        val reads = mutableListOf<String>()
        val asset: suspend (String) -> ByteArray = { reads.add(it); byteArrayOf(1, 2) }
        assertArrayEquals(byteArrayOf(1, 2), pluginImageBytes("data:image/gif;base64,AQI=", asset))
        assertArrayEquals(byteArrayOf(1, 2), pluginImageBytes("asset:icons/a.png", asset))
        assertEquals("dsh-go/v1/assets/@org/pkg/icons/a.png", pluginAssetPath("@org/pkg", "asset:icons/a.png"))
        for (src in listOf("https://example.test/track.jpg", "/uploads/a.png", "data:image/svg+xml;base64,AQI=",
            "asset:a/%2e%2e/another/x.gif", "asset:.bad/.x.jpg", "asset:x.png?token", "asset:~/../x.png",
            "asset:x.jpeg/../x.png", "data:image/png;base64," + "a".repeat(65_536))) {
            assertTrue(runCatching { pluginImageBytes(src, asset) }.isFailure)
        }
        assertEquals(listOf("asset:icons/a.png"), reads)
        assertTrue(validPluginPicture(2000, 2000))
        assertFalse(validPluginPicture(4097, 1))
        assertFalse(validPluginPicture(4096, 4096))
        assertNotNull(pluginTree(json("""{"type":"gallery","items":[]}"""), s).error)
    }

    @Test fun optionsKeepStableValuesAndVisualDataDoesNotBecomeAnotherTemplate() {
        val node = pluginTree(json("""{"type":"options","id":"pick","options":{"$":"data.choices"}}"""), s)
        val data = json("""{"choices":[{"label":"A","value":"1"},{"label":"duplicate","value":"1"},
            {"label":"B","description":"second"}],"series":{"$":"data.other"},"other":42}""")
        val resolved = node.displayValues(data)
        assertEquals(listOf(PluginOption("A", "1", null), PluginOption("B", "B", "second")), resolved.pluginOptions())
        val chart = pluginTree(json("""{"type":"chart","series":{"$":"data.series"}}"""), s)
        assertEquals(json("""{"$":"data.other"}"""), chart.displayValues(data)["series"])
        assertTrue("options" in pluginComponents.split(","))
    }

    @Test fun boundCollectionsNeverExpandThemselvesOrReinterpretActions(): Unit = runBlocking {
        val data = json("""{"body":[
                {"type":"stack","children":{"$":"data.body"}},
                {"type":"list","items":[{"title":"Quota","action":{"id":"channel","args":{"provider":"raccoon"}}}]},
                {"$":"data.ref"}
            ],"ref":{"type":"text","text":"safe"},
            "actions":[{"label":"Copy","action":"copy"},{"label":"Rebind","action":{"$":"data.action"}}],
            "action":"other"}""")
        val drafts = PluginDrafts(data, s, this) { _, _ -> error("unexpected") }
        val body = pluginTree(json("""{"type":"stack","children":{"$":"data.body"}}"""), s)
        assertEquals("list", pluginDynamicChildren(body, drafts).single().type)
        val actions = json("""{"$":"data.actions"}""")
        assertEquals("copy", drafts.pluginEntries(actions, 4).single().field("action"))
        val explicit = pluginTree(json("""{"type":"stack","children":[
            {"$":"data.ref"},{"type":"text","text":{"$":"data.action"}}]}"""), s)
        val entries = pluginDynamicChildren(explicit, drafts)
        assertEquals("safe", entries.first().raw.field("text"))
        assertEquals("other", drafts.resolve(entries.last().raw["text"]).presetString())
    }

    @Test fun optionsKeepTheFullContractLimit() {
        val choices = JsonArray((1..25).map {
            JsonObject(mapOf("label" to JsonPrimitive("Item $it"), "value" to JsonPrimitive("$it")))
        })
        val node = pluginTree(json("""{"type":"options","id":"pick","options":{"$":"data.choices"}}"""), s)
        val options = node.displayValues(json("""{"choices":$choices}""")).pluginOptions()
        assertEquals((1..24).map { it.toString() }, options.map { it.value })
    }

    @Test fun refreshFencesOldReadsActionsAndStreamFailuresEvenWithAnIdenticalView() {
        val panel = PluginPanelState()
        val initial = panel.generation
        assertTrue(panel.loaded(initial))
        val initiating = PluginPanelGuard(panel)
        val stale = PluginPanelGuard(panel)
        panel.refresh()
        initiating.acceptRefresh()
        assertFalse(panel.ready)
        assertFalse(stale.current())
        assertTrue(initiating.current())
        val read = panel.generation
        assertFalse(panel.loaded(initial))
        panel.fail(initial, "no-stream")
        assertNull(panel.failure)
        assertTrue(panel.loaded(read))
        panel.fail(read, "limit")
        assertFalse(panel.ready)
        assertFalse(initiating.current())
        assertFalse(panel.loaded(read))
        assertEquals("limit", panel.failure)
        panel.refresh()
        assertTrue(panel.loaded(panel.generation))
        assertNull(panel.failure)
        assertFalse(stale.current())
    }

    @Test fun queuedActionsCannotOutliveRefreshAndOfflineControlsCannotSubmit(): Unit = runBlocking {
        val state = PluginPanelState()
        state.loaded(state.generation)
        val sent = mutableListOf<String>()
        val drafts = PluginDrafts(JsonNull, s, this, panel = state) { action, _ ->
            sent.add(action.id)
            throw PluginFailure("timeout")
        }
        drafts.tap("a", JsonPrimitive("old"))
        state.refresh()
        state.loaded(state.generation)
        yield()
        assertTrue(sent.isEmpty())
        state.fail(state.generation, "no-stream")
        drafts.tap("b", JsonPrimitive("offline"))
        drafts.submit(form)
        drafts.edit(form.children.first(), JsonPrimitive("offline"))
        assertTrue(drafts.errors.isEmpty())
        assertEquals(JsonNull, drafts.data)
        state.refresh()
        state.loaded(state.generation)
        drafts.tap("c", JsonPrimitive("current"))
        yield()
        assertEquals(listOf("current"), sent)
        assertEquals(s.plugslotsCodeTimeout, drafts.errors["c"])
    }

    @Test fun reconnectRetainsEditsAndReadingsButDoesNotReplayQueuedActions(): Unit = runBlocking {
        val panel = PluginPanelState()
        val read = panel.generation
        panel.loaded(read)
        val posts = mutableListOf<String>()
        val drafts = PluginDrafts(json("""{"quota":"75%"}"""), s, this, panel = panel) { action, _ ->
            posts.add(action.id)
        }
        val before = PluginPanelGuard(panel)
        drafts.tap("queued", JsonPrimitive("old"))
        drafts.edit(form.children.first(), JsonPrimitive("draft"))
        panel.lost(read)
        assertFalse(drafts.enabled)
        assertFalse(before.current())
        drafts.tap("unavailable", JsonPrimitive("offline"))
        drafts.edit(form.children.first(), JsonPrimitive("offline"))
        panel.synced(read - 1)
        assertFalse(drafts.enabled)
        panel.synced(read)
        assertTrue(drafts.enabled)
        assertFalse(before.current())
        assertEquals(json("""{"quota":"75%","name":"draft"}"""), drafts.data)
        drafts.tap("current", JsonPrimitive("reconnected"))
        delay(350) // The debounce of the old edit must also have expired without posting.
        assertEquals(listOf("reconnected"), posts)
    }

    private val form = pluginTree(json("""{"v":2,"type":"form","submit":{"id":"save","args":{"mode":"normal"}},
        "children":[{"type":"textField","bind":"data.name","label":"Name","required":true,"onChange":"changed"},
            {"type":"number","bind":"data.count","label":"Count","min":1,"max":10},
            {"type":"textField","bind":"data.secret","label":"Ignore","readOnly":true}]}"""), s)

    @Test fun writablePathsAndReadBindingsHaveDifferentBoundaries() {
        val data = json("""{"items":[{"name":"A"}],"nested":{"key":1},"action":"delete"}""")
        assertEquals("A", data.lookupPluginValue("data.items[0].name").presetString())
        assertEquals("A", data.lookupPluginValue("data.items.0.name").presetString())
        assertNull(data.lookupPluginValue("other.items[0].name"))
        assertTrue(writablePath("data.nested.key"))
        for (invalid in listOf("data.items[0]", "data.items.0", "data.constructor", "data.__proto__", "data..a", "host.id"))
            assertFalse(writablePath(invalid))
        assertNull(json("""{"$":"data.action"}""").controlAction(data))
        val action = json("""{"id":"save","args":{"value":{"$":"data.nested.key"}}}""").controlAction(data)
        assertEquals(json("""{"value":1}"""), action?.args)
    }

    @Test fun refusesReservedRolesPasswordInputsOverlappingBindingsAndUntrustedPatterns() {
        val tree = pluginTree(json("""{"v":2,"type":"stack","children":[
          {"type":"textField","label":"OK","bind":"data.a"},
          {"type":"textField","label":"duplicate","bind":"data.a.b"},
          {"type":"textField","label":"secret","password":true},
          {"type":"textField","label":"patterns","pattern":"(a+)+"},
          {"type":"text","role":"approval","text":"system"},
          {"type":"slider","label":"bad","step":0.0000001}
        ]}"""), s)
        assertEquals(listOf(null, s.plugInputDuplicateBinding, s.plugInputNoPassword, s.plugInputNamedPattern,
            s.plugViewStyleReserved, s.plugInputInvalidValue), tree.children.map { it.error })
        assertEquals(1, tree.fields.size)
        assertNull(inputDate("2026-02-29"))
        assertNotNull(inputDate("2024-02-29"))
        assertTrue(pluginComponents.contains("toggle"))
    }

    @Test fun submitValidatesCancelsPendingChangesAndNeverOverwritesLaterEdits(): Unit = runBlocking {
        val started = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val calls = mutableListOf<Pair<PluginControlAction, Long?>>()
        val drafts = PluginDrafts(json("""{"secret":"private"}"""), s, this) { action, tapped ->
            calls.add(action to tapped)
            if (action.id == "save") { started.complete(Unit); done.await() }
        }
        val (name, count) = form.children
        drafts.submit(form)
        assertEquals(s.plugInputRequired, drafts.errors[name.path])
        drafts.edit(name, JsonPrimitive("first"))
        drafts.edit(count, JsonPrimitive("999"))
        drafts.submit(form)
        assertEquals(s.plugInputBounds("1", "10"), drafts.errors[count.path])
        drafts.edit(count, JsonPrimitive("8"))
        drafts.submit(form)
        withTimeout(3000) { started.await() }
        assertEquals("save", calls.single().first.id)
        assertNotNull(calls.single().second)
        val values = calls.single().first.args.nested("values")
        assertEquals(setOf("data.name", "data.count"), values.keys)
        assertEquals("first", values.field("data.name"))
        assertEquals(8.0, values["data.count"].panelNumber(), 0.0)
        drafts.edit(name, JsonPrimitive("second"))
        drafts.patch(json("""{"name":"server","count":6}"""))
        done.complete(Unit)
        withTimeout(3000) { while (drafts.busy.isNotEmpty() || calls.size < 2) delay(10) }
        assertEquals("second", drafts.value(name).presetString())
        assertEquals(6L, drafts.value(count).presetNumber())
        assertEquals(listOf("save", "changed"), calls.map { it.first.id })
        assertEquals("second", calls.last().first.args.field("value"))
        assertNull(calls.last().second)
    }
}
