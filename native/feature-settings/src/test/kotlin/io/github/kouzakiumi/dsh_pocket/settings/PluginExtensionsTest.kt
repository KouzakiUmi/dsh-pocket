package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

class PluginExtensionsTest {
    private fun json(raw: String) = Json.parseToJsonElement(raw).jsonObject

    @Test fun worktreeRequiresTheCurrentForgeModuleAndKeepsCreatedTreesOutOfCancellation() {
        val module = PluginBundleRow("ui", WORKTREE_UI_MODULE)
        val forge = PluginBundle("forge", enabled = true, rows = listOf(module))
        assertTrue(listOf(forge).ownsWorktreeUi())
        assertFalse(listOf(forge.copy(enabled = false)).ownsWorktreeUi())
        assertFalse(listOf(forge.copy(rows = listOf(module.copy(moduleName = "forgePanel")))).ownsWorktreeUi())
        val tree = WorktreeReading(json("""{"checkout":{"state":"ready"},"worktree":{
            "request":{"name":"work"},"created":{"path":"/repo/work","branch":"work"}}}"""))
        assertFalse(tree.requested)
        assertTrue(tree.actions.isEmpty())
        assertEquals("/repo/work", tree.location)
        val blocked = WorktreeReading(json("""{"checkout":{"state":"ready"},
            "worktree":{"editable":true,"blocker":"read-only"}}"""))
        assertFalse(WorktreeAction.Request in blocked.actions)
        val bases = worktreeBases(json("""{"remotes":[{"branches":[{"ref":"refs/remotes/a/main","name":"main"}]},
            {"branches":[{"ref":"refs/remotes/b/main","name":"main"}]}]}"""))
        assertEquals(listOf("refs/remotes/a/main", "refs/remotes/b/main"), bases.keys.toList())
        assertEquals(json("""{"sessionId":"s","from":null,"name":null}"""), worktreeArgs(WorktreeAction.Request, "s"))
        assertEquals(json("""{"sessionId":"s","fetch":false}"""), worktreeArgs(WorktreeAction.Fetched, "s"))
    }

    @Test fun unsubmittedDraftOnlyOffersComposerActionsAndDoesNotInventASessionId() {
        val actions = listOf("composer.tools", "message.actions", "composer.actions", "session.actions", "composer.strip")
            .map { PluginActionSpec("tools", "Tools", it, "id", "Tool", null, emptySet(), emptyList(), null, false, true) }
        val source = ConversationPlugins(actions = actions, turnNotes = mapOf("tools" to "note"))
        val draft = source.newComposerOnly()
        assertEquals(listOf("composer.tools", "composer.actions", "composer.strip"), draft.actions.map { it.surface })
        assertTrue(draft.turnNotes.isEmpty())
        assertTrue(pluginScope("").isEmpty())
        assertEquals(actions, source.actions)
        assertEquals(json("""{"sessionId":"actual"}"""), pluginScope("actual"))
    }

    @Test fun turnNotesUseTheFirstReadyFeedPerEnabledPackageAndCannotActAsButtons() {
        val declarations = json("""{"v":1,"plugins":[
            {"pkg":"tools","contributes":{"turn.note":[{"id":"not-ready"},{"id":"note","ready":true},
                {"id":"ignored","ready":true}]}},
            {"pkg":"disabled","contributes":{"turn.note":[{"id":"other","ready":true}]}}
        ]}""")
        val all = conversationPluginsFrom(listOf(PluginBundle("tools", enabled = true, installed = true)),
            null, declarations, "en")
        assertEquals(mapOf("tools" to "note"), all.turnNotes)
        assertTrue(all.actions.isEmpty())
        val off = updatePluginSurface(null, "local:local", "tools", TURN_NOTE, false)
        assertEquals(setOf("tools"), hiddenConversationPanels(off, "local:local", TURN_NOTE))
        assertTrue(hiddenConversationPanels(off, "local:local", "message.actions").isEmpty())
        val data = json("""{"2":{"text":"Read","tone":"good","action":"ignored"},"3":{"text":23}}""")
        assertEquals("Read" to "good", pluginTurnNote(data, 2))
        assertNull(pluginTurnNote(data, 1))
        assertNull(pluginTurnNote(data, 3))
    }

    @Test fun speechEventsRequireLocalSilenceAndCannotRestartAnInterruptedDownload() {
        val roles = PluginMediaRoles()
        assertTrue(roles.start("audio"))
        assertFalse(roles.start("audio"))
        assertFalse(roles.edge("voice.speechStart", true))
        assertTrue(roles.start("voice"))
        assertTrue(roles.start("overlay"))
        assertFalse(roles.edge("voice.speechStart", false))
        assertTrue("audio" in roles)
        assertTrue(roles.edge("voice.speechStart", true))
        assertTrue(roles.speaking && roles.audioFinished)
        assertFalse(roles.edge("voice.speechStart", true))
        assertFalse("audio" in roles)
        assertFalse(roles.start("audio"))
        assertEquals(listOf("voice.stopped", "overlay.closed"), roles.terminals())
        assertTrue(roles.edge("voice.speechEnd", false))
        assertFalse(roles.edge("voice.speechEnd", false))
        assertTrue(roles.end("voice") && roles.end("overlay") && roles.empty)
    }

    @Test fun declinedOrBusyMicEndsOnlyListeningAndEachRoleEndsOnce() {
        val roles = PluginMediaRoles()
        assertTrue(roles.start("audio") && roles.start("voice"))
        assertTrue(roles.end("voice"))
        assertFalse(roles.start("voice"))
        assertFalse(roles.end("voice"))
        assertFalse(roles.audioFinished)
        assertEquals(listOf("audio.stopped"), roles.terminals())
        assertTrue(roles.end("audio"))
        assertTrue(roles.audioFinished && roles.empty)
        assertFalse(roles.end("audio"))
    }

    @Test fun listeningConsentRetainsExplicitRefusalsAndSeparatesHostsAndPlugins() {
        val original = listOf("1:ssh:other|tools", "0:local:local|reader", "future")
        val key = "local:local|tools"
        assertNull(pluginConsent(original, key))
        val saved = updatedPluginConsent(original, key, false)
        assertEquals(false, pluginConsent(saved, key))
        assertEquals(true, pluginConsent(saved, "ssh:other|tools"))
        assertEquals(false, pluginConsent(saved, "local:local|reader"))
        val enabled = updatedPluginConsent(saved, key, true)
        assertEquals(original + "1:$key", enabled)
        assertEquals(true, pluginConsent(enabled, key))
    }

    @Test fun clipCaptionAndSpeechNeedBothADeclaredResourceAndNegotiatedFeature() {
        val guest = PluginBundle("tools", enabled = true, installed = true)
        val native = json("""{"v":1,"plugins":[{"pkg":"tools","capabilities":["audio","micro","overlay","voice"],
            "contributes":{"media":[{"id":"clip"},{"id":"other"},{"id":"excess"}],
            "micro":[{"id":"line"}],"overlays":[{"id":"caption","channel":"line"}],
            "panels":[{"id":"shown","micro":"line"},{"id":"unknown","micro":"undeclared"}],
            "composer.actions":[{"id":"read","label":"Play","requires":["audio"]},
            {"id":"listen","label":"Listen","requires":["voice"]}]}}]}""")
        val features = setOf("audio", "micro", "overlay")
        val catalog = conversationPluginsFrom(listOf(guest), null, native, "en", false, features)
        val caps = catalog.media.getValue("tools")
        assertEquals(caps, catalog.detail().media["tools"])
        assertEquals("read", catalog.actions.single().id)
        assertEquals(listOf("line", null), catalog.panels.map { it.micro })
        assertEquals("line", caps.overlays.getValue("caption").channel)
        val raw = """{"type":"audio","op":"play","lease":"lease1","instance":"i","src":"media:clip","key":"v1"}"""
        val clip = checkNotNull(json(raw).pluginMediaEffect())
        assertTrue(caps.permits(clip, features))
        assertFalse(caps.permits(clip, features - "audio"))
        assertFalse(caps.permits(clip.copy(resource = "excess"), features))
        assertNull(json(raw.replace("media:clip", "file:///clip")).pluginMediaEffect())
        assertNull(json(raw.replace("v1", "../path")).pluginMediaEffect())
        assertNull(json(raw.replace("play", "pause")).pluginMediaEffect())
        assertNull(json(raw.replace("lease1", "")).pluginMediaEffect())
        assertNull(json(raw).asPluginEffect(gesture = true, static = true))
        assertNull(json(raw).fileCallbackEffect())
        assertNull(pluginCapabilityEvent(features, "lease", 1, "voice.speechStart", null))
        assertNull(pluginCapabilityEvent(features, "lease", 1, "audio.data", "data"))
        val event = checkNotNull(pluginCapabilityEvent(features, "lease", 1, "audio.ended", "x".repeat(200)))
        assertEquals("cap.event", event.field("t"))
        assertEquals(120, event.field("reason")?.length)
    }

    @Test fun fileRequirementsNeedThePlatformAndTheSameEnabledPackageDeclaration() {
        val bundles = listOf(PluginBundle("tools", enabled = true, installed = true))
        val raw = """{"v":1,"plugins":[{"pkg":"tools","capabilities":["files"],"contributes":{
            "composer.tools":[{"id":"choose","label":"Pick","requires":["files"]},
              {"id":"unknown","label":"Unknown","requires":["files","micro"]}],
            "panels":[{"id":"doc","requires":["files"]},{"id":"hidden","requires":"files"}]}}]}"""
        val unavailable = conversationPluginsFrom(bundles, null, json(raw), "en", supportsFiles = false)
        assertTrue(unavailable.actions.isEmpty() && unavailable.panels.isEmpty() && unavailable.filePlugins.isEmpty())
        val undeclared = conversationPluginsFrom(bundles, null,
            json(raw.replace(""""capabilities":["files"]""", """"capabilities":[]""")), "en", supportsFiles = true)
        assertTrue(undeclared.actions.isEmpty() && undeclared.panels.isEmpty() && undeclared.filePlugins.isEmpty())
        val active = conversationPluginsFrom(bundles, null, json(raw), "en", supportsFiles = true)
        assertEquals(setOf("tools"), active.filePlugins)
        assertEquals("doc", active.panels.single().id)
        assertEquals("choose", active.actions.single().id)
    }

    @Test fun fileCallbacksOnlyAcceptDataAndNoticesAndNeverRenewTheTap() {
        val request = "a".repeat(32)
        val raw = """{"type":"pickImage","request":"$request","action":"receive",
            "maxFiles":4,"maxBytes":8388608,"maxTotalBytes":16777216}"""
        assertTrue(checkNotNull(json(raw).pluginPick()).images)
        assertNull(json(raw).asPluginEffect(true, static = true))
        assertNull(json(raw).asPluginEffect(true, deferred = true))
        assertNull(json(raw).fileCallbackEffect())
        for ((key, bad) in listOf(request to "../bad", "8388608" to "8388609",
            "16777216" to "16777217", "4," to "5,", "receive" to "bad/path", "8388608" to "\"100\"")) {
            assertNull(json(raw.replace(key, bad)).pluginPick())
        }
        for (action in listOf("command", "open", "insert", "copy", "link")) {
            assertNull(json("""{"$action":"test"}""").fileCallbackEffect())
        }
        assertEquals("toast", json("""{"toast":"sent"}""").fileCallbackEffect()?.type)
        assertEquals("patch", json("""{"patch":{"count":1}}""").fileCallbackEffect()?.type)
        assertEquals("refresh", json("""{"refresh":"summary"}""").fileCallbackEffect()?.type)
    }

    @Test fun namedDataEffectsUseTheTargetPanelsOwnScope() {
        val source = ConversationPanelEntry("tools", "source", "Source", "Tools", true, true, false)
        val target = ConversationPanelEntry("tools", "target", "Target", "Tools", false, true, false)
        val catalog = ConversationPlugins(panels = listOf(source, target))
        val effect = checkNotNull(json("""{"type":"patch","id":"target","data":{"count":1}}""").asPluginEffect(true))

        assertEquals(target, catalog.effectPanel("tools", effect, source))
        assertNull(catalog.effectPanel("other", effect, source))
        assertEquals(source, catalog.effectPanel("tools", effect.copy(panel = null), source))
        val refresh = checkNotNull(json("""{"type":"refresh","id":"source"}""").asPluginEffect(false))
        assertEquals(source, catalog.effectPanel("tools", refresh, target))
        val global = source.copy(sessionScoped = false)
        assertEquals(global, catalog.effectPanel("tools", refresh, global))
        assertEquals(global, catalog.effectPanel("tools", refresh, target, hasSession = false))
        assertNull(catalog.effectPanel("tools", refresh.copy(panel = "unknown"), target))
        assertNull(json("""{"type":"refresh","id":""}""").asPluginEffect(false))
        assertNull(json("""{"type":"patch","id":false,"data":{}}""").asPluginEffect(false))
        assertNull(json("""{"patch":{"count":1},"id":"target"}""").asPluginEffect(true))
    }

    @Test fun surfacePreferencesShareFlutterKeysAndPreserveOtherHosts() {
        val raw = """{"ssh:1|tools":["future"],"ssh:2|tools":["message.actions"]}"""
        val changed = updatePluginSurface(raw, "ssh:1", "tools", "composer.actions", false)
        assertEquals(setOf("tools"), hiddenConversationPanels(changed, "ssh:1", "composer.actions"))
        assertEquals(setOf("tools"), hiddenConversationPanels(changed, "ssh:2", "message.actions"))
        assertEquals(json(raw), json(updatePluginSurface(changed, "ssh:1", "tools", "composer.actions", true)))
        assertTrue(runCatching { updatePluginSurface("bad", "ssh:1", "tools", "panels", true) }.isFailure)
    }

    @Test fun pluginDetailListsOnlyWebPlacesThatStillNeedSeparateNavigation() {
        val slots = json("""{
          "conversation.input.dock":[{"package":"tools"}],
          "conversation.input.extra":[{"package":"tools"}],
          "plugins.detail.section":[{"package":"tools"}],
          "sidebar.right.pane.tab":[{"package":"tools"}],
          "conversation.chat.extra":[{"package":"other"}],
          "settings.item":[{"package":"tools","official":true}],
          "shell.overlay":[{"package":"tools"}],
          "deliverables.images":[{"package":"tools"}]
        }""")
        assertEquals(listOf(PluginWebPlace.Composer, PluginWebPlace.Overlay, PluginWebPlace.Files),
            slots.pluginWebPlaces("tools"))
        assertEquals(listOf(PluginWebPlace.Messages), slots.pluginWebPlaces("other"))
        assertTrue(PluginWebPlace.Messages.scoped)
        assertFalse(PluginWebPlace.Sidebar.scoped)
        assertEquals(listOf(PluginWebPlace.Composer, PluginWebPlace.Files), slots.pluginWebPlaces("tools", true))
    }

    @Test fun isolatedDetailPagesRequireExactOccupiedCellsAndPreserveTheirRegisteredWebDestination() {
        val bundle = PluginBundle("tools", enabled = true, installed = true)
        val strings = L10n.forTag("en")
        val slots = json("""{
            "settings.plugins.tab":[{"package":"tools","cell":"setup","label":{"en":"Controls"}}],
            "sidebar.footer.action":[{"package":"tools","cell":"one"},{"package":"tools","cell":"two","official":true}],
            "plugins.detail.section":[{"package":"tools","cell":"detail"},{"package":"tools","cell":"old","inferred":true}]
        }""")
        val pages = slots.detailPages(bundle, PluginSeats(), strings)
        assertEquals(listOf("one", "setup", "detail"), pages.map { it.spec.cell })
        assertEquals("Controls", pages[1].title)
        assertEquals(json("""{"web":{"sidebar":true},"then":{"sidebar":true}}"""), pages[0].spec.target())
        assertEquals(json("""{"web":{"settings":"plugins"},"then":{"settingsPlugin":"setup"}}"""), pages[1].spec.target())
        assertEquals("#dsh-go-island=settings.plugins.tab,settings.onboarding", pages[1].spec.fragment)
        assertEquals(json("""{"web":{"panel":"plugins"},"then":{"plugin":"tools"}}"""), pages[2].spec.target())
        assertTrue(slots.pluginWebPlaces("tools").isEmpty())
        assertTrue(slots.detailPages(bundle.copy(enabled = false), PluginSeats(), strings).isEmpty())
        val seats = PluginSeats(mapOf(SIDEBAR_FOOTER to mapOf("tools" to "hidden"), SETTINGS_TAB to mapOf("tools" to "web")))
        val remaining = slots.detailPages(bundle, seats, strings)
        assertEquals(2, remaining.size)
        assertTrue(remaining.first().webOnly)
        assertEquals(PluginWebPlace.SettingsPlugins, remaining.first().place)
    }

    @Test fun featuresUseRootPanelsAndSettingsKeepAllPagesWithinOnlyTheHighestPriorityLevel() {
        val bundles = listOf("tools", "meter", "extra").map {
            PluginBundle(it, enabled = true, installed = true, meta = PluginDisplayMeta(icon = "folder-open"))
        }
        val inventory = json("""{"v":1,"slots":{
            "main":[{"package":"tools","cell":"report"}],
            "sidebar.panellist":[{"package":"tools","cell":"report","label":"Report","icon":"history"}],
            "sidebar.right.pane.tab":[{"package":"tools","cell":"inspector"}],
            "settings.section":[{"package":"tools","cell":"one","label":"Tools","icon":"edit"}],
            "settings.general.item":[{"package":"tools","cell":"two","label":"More"}],
            "plugins.bundle.config":[{"package":"tools","cell":"tools"},{"package":"meter","cell":"meter"}],
            "plugins.row.config":[{"package":"meter","cell":"meter#read"}]
        }}""")
        val contributions = json("""{"v":1,"plugins":[{"pkg":"tools","contributes":{"panels":[
            {"id":"report","title":"Native","icon":"copy","placement":["features","chat.panel"]}
        ]}}]}""")
        val panes = conversationPluginsFrom(bundles, inventory, contributions, "en")
        val forms = bundles.map { PluginConfigEntrySummary(it.name, it.name, configurable = true) }
        val catalog = PluginHostCatalog(bundles, panes, forms)
        val s = L10n.forTag("en")
        val panel = catalog.rows(true, PluginSeats(), s, true).single()
        assertEquals("Native", panel.title)
        assertEquals("tools", panel.pkg)
        assertEquals("copy", panel.icon)
        assertFalse(checkNotNull(panel.panel).sessionScoped)
        val web = catalog.rows(true, PluginSeats(mapOf("main" to mapOf("tools" to "web"))), s, true).single()
        assertEquals("Report", web.title)
        assertEquals("history", web.icon)
        val root = checkNotNull(web.seam)
        assertTrue(root.webOnly)
        assertEquals(json("""{"sidebar":true}"""), root.spec.openTarget())
        val settings = catalog.rows(false, PluginSeats(), s, true)
        assertEquals(listOf("Tools", "More", "meter", "extra"), settings.map { it.title })
        assertEquals(listOf("tools", "tools", "meter", "extra"), settings.map { it.pkg })
        assertEquals(listOf("edit", "folder-open", "folder-open", "folder-open"), settings.map { it.icon })
        assertEquals(json("""{"settings":"one","settingsPackage":"tools","settingsLabels":["Tools"]}"""),
            settings.first().seam?.spec?.openTarget())
        assertEquals("extra", settings.single { it.config != null }.config?.entryId)
        val hidden = PluginSeats(mapOf(SETTINGS_SECTION to mapOf("tools" to "hidden"), GENERAL_ITEM to mapOf("tools" to "hidden")))
        assertEquals(listOf("meter", "extra"), catalog.rows(false, hidden, s, true).map { it.title })
        val native = PluginSeats(mapOf("plugins.bundle.config" to mapOf("meter" to "native")))
        assertEquals(listOf("meter", "extra"), catalog.rows(false, native, s, true).mapNotNull { it.config?.entryId })
    }

    @Test fun composerIconsUseThePluginVocabularyAndOnlyTheCurrentBundleMaySupplyAnImage() {
        val contributions = json("""{"v":1,"plugins":[{"pkg":"tools","icon":"workflow","contributes":{
            "composer.tools":[{"id":"folder","icon":"folder-open","label":"Folder"}],
            "composer.actions":[{"id":"reply","icon":"shield","label":"Reply"}],
            "composer.strip":[{"id":"stats","text":"Ready","live":true,"icon":"copy"}]
        }},{"pkg":"meter","contributes":{"composer.strip":[{"id":"status","text":"Meter"}]}}]}""")
        fun actions(image: String) = conversationPluginsFrom(listOf("tools", "meter").map {
            PluginBundle(it, enabled = true, installed = true, meta = PluginDisplayMeta(icon = image))
        }, null, contributions, "en").newComposerOnly().actions.associateBy { it.id }
        val first = actions("https://cdn.example.org/first.png")
        assertEquals("folder-open", first.getValue("folder").icon)
        assertNull(first.getValue("folder").stripAvatar)
        assertEquals("workflow", first.getValue("reply").icon)
        val spec = first.getValue("stats")
        assertEquals(PluginStripLine("Ready", 0xe01e), pluginStripLine(spec, null))
        assertEquals(PluginStripLine("Now", 0xe0c4),
            pluginStripLine(spec, json("""{"text":"Now","icon":"robot"}""")))
        val invalid = json("""{"text":"Now","icon":"https://external.example.org/hidden.png"}""")
        assertEquals(0xe01e, pluginStripLine(spec, invalid).glyph)
        assertNull(pluginStripLine(first.getValue("status"), invalid).glyph)
        assertEquals("https://cdn.example.org/first.png", first.getValue("status").stripAvatar)
        val second = actions("https://cdn.example.org/second.png")
        assertEquals("https://cdn.example.org/second.png", second.getValue("status").stripAvatar)
    }

    @Test fun onlyActiveThirdPartyModelRowsCanOpenTheCurrentSessionsModelMenu() {
        val installed = listOf(PluginBundle("tools", enabled = true, installed = true))
        val inventory = json("""{"v":1,"slots":{
            "conversation.input.model.options":[{"package":"tools","cell":"lost","active":false},
                {"package":"tools","cell":"official","official":true},
                {"package":"tools","cell":"inferred","inferred":true},
                {"package":"absent","cell":"no"},{"package":"tools","cell":"ok","label":"Modes"}],
            "conversation.input.model.pane":[{"package":"tools","cell":"pane"}]
        }}""")
        val panes = conversationPluginsFrom(installed, inventory, null, "en")
        val option = panes.modelOptions.single()
        assertEquals("Modes", option.title)
        assertEquals("ok", option.cell)
        assertTrue(panes.pages.isEmpty())
        assertTrue(panes.newComposerOnly().modelOptions.isEmpty())
        val island = option.island("current")
        assertTrue(island.valid(inventory))
        assertFalse(island.copy(cell = "lost").valid(inventory))
        assertFalse(island.maskOfficial)
        assertEquals(json("""{"session":"current","then":{"modelMenu":true}}"""), island.target())
        assertTrue(runCatching { island.copy(session = null).target() }.isFailure)
        assertTrue(runCatching { island.copy(cell = "").target() }.isFailure)
        assertTrue(runCatching { island.copy(slot = "conversation.input.model.pane").target() }.isFailure)
    }

    @Test fun legacyQuotaLinksRequireAnAvailablePanelInTheSamePackageAndBackend() {
        val bundles = listOf("router", "other").map { PluginBundle(it, enabled = true, installed = true) }
        fun catalog(ready: Boolean, backend: String, link: Boolean = true): ConversationPlugins {
            val target = if (link) ",\"panel\":\"quota\"" else ""
            val raw = json("""{"v":1,"plugins":[
                {"pkg":"router","contributes":{
                    "composer.strip":[{"id":"usage","text":"72%","backends":["*"],"tappable":true$target}],
                    "panels":[{"id":"quota","ready":$ready,"backends":["$backend"],"placement":"chat.panel"}]}},
                {"pkg":"other","contributes":{"panels":[{"id":"quota","ready":true,"backends":["*"]}]}}
            ]}""")
            return conversationPluginsFrom(bundles, null, raw, "en", backend = "codex")
        }
        val active = catalog(true, "codex")
        val linked = active.actions.single()
        assertTrue(linked.tappable)
        assertEquals("quota", linked.panel)
        val hidden = active.copy(panels = active.panels.filterNot { it.pkg == "router" }).bindStripPanels()
        for (panes in listOf(catalog(false, "codex"), catalog(true, "dsh"), hidden)) {
            val strip = panes.actions.single()
            assertEquals("72%", pluginStripLine(strip, null).text)
            assertFalse(strip.tappable)
            assertNull(strip.panel)
        }
        // Current bridges omit the link when an independent strip handler can respond.
        val handler = catalog(false, "codex", link = false).actions.single()
        assertTrue(handler.tappable)
        assertNull(handler.panel)
    }

    @Test fun declarationsRequireEnabledBundlesAndSurfaceSpecificConsent() {
        val bundles = listOf(PluginBundle("tools", enabled = true, installed = true))
        val native = json("""{"v":1,"plugins":[
            {"pkg":"tools","wants":["message","draft","clipboard","other"],"contributes":{
                "composer.tools":[{"id":"off","label":"no","ready":false},{"id":"voice","label":"no","requires":["voice"]},
                    {"id":"one","label":"Long tool label"},{"id":"two","label":"2"},{"id":"three","label":"3"}],
                "composer.actions":[{"id":"static","label":"A","effect":{"insert":"hello"}}],
                "message.actions":[{"id":"reply","label":"R"}],
                "composer.strip":[{"id":"strip","text":"status","panel":"meter","live":true}],
                "panels":[{"id":"meter","placement":"plugin","presentation":"sheet"}]
            }},
            {"pkg":"absent","contributes":{"session.actions":[{"id":"bad","label":"bad"}]}}
        ]}""")
        val catalog = conversationPluginsFrom(bundles, null, native, "en")
        val tools = catalog.actions.filter { it.surface == "composer.tools" }
        assertEquals(listOf("one", "two"), tools.map { it.id })
        assertEquals("Long too", tools.first().label)
        assertEquals(setOf("draft", "clipboard"), tools.first().wants)
        assertEquals(setOf("message"), catalog.actions.single { it.id == "reply" }.wants)
        assertTrue(catalog.actions.single { it.id == "static" }.wants.isEmpty())
        assertTrue(catalog.actions.single { it.live }.tappable)
        assertFalse(catalog.actions.any { it.pkg == "absent" })
        assertTrue(catalog.panels.isEmpty())
        assertTrue(catalog.pluginPanels.single().sheet)
        assertFalse(catalog.pluginPanels.single().sessionScoped)
        val hidden = """{"ssh:1|tools":["composer.tools"],"ssh:2|other":["composer.tools"]}"""
        assertEquals(setOf("tools"), hiddenConversationPanels(hidden, "ssh:1", "composer.tools"))
        assertTrue(hiddenConversationPanels(hidden, "ssh:1", "message.actions").isEmpty())
    }

    @Test fun gestureAndDeferredEffectAllowlistsDoNotOverlapDataOnlyChanges() {
        val insert = json("""{"insert":"hello"}""")
        assertNull(insert.asPluginEffect(false))
        assertEquals("hello", insert.asPluginEffect(true, deferred = true)?.text)
        val patch = json("""{"patch":{"count":2}}""")
        assertNotNull(patch.asPluginEffect(false))
        assertNull(patch.asPluginEffect(true, static = true))
        val command = json("""{"type":"command","name":"/plan","args":"a"}""")
        assertEquals("/plan a", command.asPluginEffect(true)?.text)
        assertNull(command.asPluginEffect(true, deferred = true))
        assertNull(json("""{"command":"  /permission "}""").asPluginEffect(true))
        assertNull(json("""{"open":"unknown"}""").asPluginEffect(true))
        assertEquals("meter", json("""{"open":"panel:meter"}""").asPluginEffect(true)?.panel)
        assertNull(json("""{"link":"https://login@example.com/"}""").asPluginEffect(true))
        assertNull(json("""{"link":"http://example.com/"}""").asPluginEffect(true))
        assertEquals("https://example.com/", json("""{"link":"https://example.com/"}""").asPluginEffect(true)?.text)
        assertNull(json("""{"type":"send","text":"immediate"}""").asPluginEffect(true))
    }

    @Test fun worktreeBranchPageReportsEmptyStateAndTruncationBeyondLimit() {
        val empty = worktreeBranchPage(emptyMap())
        assertTrue(empty.shown.isEmpty())
        assertEquals(0, empty.total)
        assertFalse(empty.truncated)

        val few = (1..3).associate { "refs/heads/b$it" to "b$it" }
        val smallPage = worktreeBranchPage(few)
        assertEquals(3, smallPage.shown.size)
        assertEquals(3, smallPage.total)
        assertFalse(smallPage.truncated)

        val many = (1..75).associate { "refs/heads/b$it" to "b$it" }
        val capped = worktreeBranchPage(many)
        assertEquals(60, capped.shown.size)
        assertEquals(75, capped.total)
        assertTrue(capped.truncated)
    }
}
