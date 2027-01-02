package io.github.kouzakiumi.dsh_pocket.chat

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10n
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.L10nLocale
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.remoteDirectoryErrUnreadable
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.stateEngineAuthFailed
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class WorkspaceFolderPickerTest {
    @get:Rule val rule = createComposeRule()
    private val en = L10n.of(L10nLocale.En)

    private class Host(val list: suspend (String?) -> DshRpcResult) : DshCarrier {
        override val kind = "test"
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            assertEquals("directoryPicker/list", endpoint)
            return list(args["path"]?.jsonPrimitive?.content)
        }
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
    }

    private fun listing(json: String) = DshRpcResult.Ok(Json.parseToJsonElement(json))
    private fun node(tag: String) = rule.onNodeWithTag(tag)

    @Test fun locationsDoNotReadUntilSelectedAndCreationDoesNotRegisterTheNewDirectory() {
        val calls = mutableListOf<String>()
        val picked = mutableListOf<String>()
        val host = object : DshCarrier {
            override val kind = "http"
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                val path = args["path"]?.jsonPrimitive?.content
                calls.add("$endpoint $path")
                if (endpoint == "directoryPicker/createDirectory") {
                    assertEquals("project", args["name"]?.jsonPrimitive?.content)
                    return DshRpcResult.Ok(kotlinx.serialization.json.JsonPrimitive("/sdcard/Download/project"))
                }
                return listing("""{"path":"$path","home":"/root"}""")
            }
            override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceFolderPicker(host, en, {}, { picked += it; null }, {},
                    recent = listOf("/sdcard/Download"), managedLocal = true, phoneStorage = true, locationsFirst = true)
            }
        }
        node("folder-recent-0").assertDoesNotExist()
        rule.runOnIdle { assertEquals(emptyList<String>(), calls) }
        node("folder-location-downloads").performScrollTo().performClick()
        node("folder-path").assertTextEquals("/sdcard/Download")
        node("folder-create").performClick()
        node("folder-input").performTextInput("../unsafe")
        node("folder-input-confirm").assertIsNotEnabled()
        node("folder-input").performTextReplacement("project")
        val confirm = checkNotNull(node("folder-input-confirm").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { confirm(); confirm() }
        node("folder-path").assertTextEquals("/sdcard/Download/project")
        node("folder-back").performClick()
        node("folder-path").assertTextEquals("/sdcard/Download")
        rule.runOnIdle {
            assertEquals(emptyList<String>(), picked)
            assertEquals(listOf("directoryPicker/list /sdcard/Download", "directoryPicker/createDirectory /sdcard/Download",
                "directoryPicker/list /sdcard/Download/project", "directoryPicker/list /sdcard/Download"), calls)
        }
        node("folder-pick").performClick()
        rule.runOnIdle { assertEquals(listOf("/sdcard/Download"), picked) }
    }

    @Test fun typedAbsolutePathIsBrowsedBeforeConfirmationAndBackReturnsToLocations() {
        val calls = mutableListOf<String?>()
        val host = Host { path ->
            calls.add(path)
            listing("""{"path":"C:/work"}""")
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceFolderPicker(host, en, {}, { error("Unexpected pick") }, {}, phoneStorage = true,
                    workingDir = "C:/home", locationsFirst = true)
            }
        }
        node("folder-location-downloads").assertDoesNotExist()
        node("folder-location-default").assertExists()
        node("folder-type").performClick()
        node("folder-input").performTextInput("relative")
        node("folder-input-confirm").assertIsNotEnabled()
        node("folder-input").performTextReplacement("C:/work/")
        node("folder-input-confirm").performClick()
        node("folder-path").assertTextEquals("C:/work")
        node("folder-back").performClick()
        node("folder-locations").assertExists()
        rule.runOnIdle { assertEquals(listOf("C:/work"), calls) }
    }

    @Test fun recentFoldersRequireAnExplicitTapOnAValidCurrentShortcut() {
        val calls = mutableListOf<String?>()
        val host = Host { path ->
            calls.add(path)
            when (path) {
                null -> listing("""{"path":"/home","home":"/home"}""")
                "/mnt/New folder" -> listing("""{"path":"/mnt/New folder","home":"/home"}""")
                else -> error("Unexpected request $path")
            }
        }
        var recent by mutableStateOf(listOf("/home", "relative", "/bad\npath", "/old", "/old"))
        rule.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceFolderPicker(host, en, {}, { error("Unexpected pick") }, {}, recent = recent)
            }
        }
        node("folder-recent-0").assertTextEquals("/old")
        node("folder-recent-1").assertDoesNotExist()
        val stale = checkNotNull(node("folder-recent-0").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { recent = listOf("/mnt/New folder") }
        node("folder-recent-0").assertTextEquals("/mnt/New folder")
        rule.runOnIdle { stale() }
        rule.runOnIdle { assertEquals(listOf<String?>(null), calls) }
        node("folder-recent-0").performClick()
        node("folder-path").assertTextEquals("/mnt/New folder")
        node("folder-recent-0").assertDoesNotExist()
        rule.runOnIdle { assertEquals(listOf(null, "/mnt/New folder"), calls) }
    }

    @Test fun navigatesUsingHostPathsAndConfirmsOnlyTheVisibleDirectoryOnce() {
        val calls = mutableListOf<String?>()
        val picks = mutableListOf<String>()
        val save = CompletableDeferred<String?>()
        var shown by mutableStateOf(true)
        val host = Host { path ->
            calls.add(path)
            when (path) {
                null -> listing("""
                    {"path":"/home/u","home":"/home/u",
                    "crumbs":[{"name":"/","path":"/"},{"name":"u","path":"/home/u"}],
                    "entries":[{"name":"secret","path":"/mnt/project","hidden":true}]}
                """)
                "/" -> listing("""{"path":"/","home":"/home/u"}""")
                "/mnt/project" -> listing("""{"path":"/mnt/project"}""")
                else -> error("Unexpected path")
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                if (shown) WorkspaceFolderPicker(host, en, { shown = false }, { path ->
                    picks += path
                    save.await()
                }, { error("Unexpected sign-in") })
            }
        }
        node("folder-child-secret").assertDoesNotExist()
        node("folder-ancestor-/").performClick()
        node("folder-path").assertTextEquals("/")
        node("folder-home").performClick()
        node("folder-hidden").performClick()
        node("folder-child-secret").performClick()
        node("folder-path").assertTextEquals("/mnt/project")
        assertEquals(listOf(null, "/", null, "/mnt/project"), calls)
        assertEquals(emptyList<String>(), picks)
        val click = checkNotNull(node("folder-pick").fetchSemanticsNode().config[SemanticsActions.OnClick].action)
        rule.runOnIdle { click(); click() }
        node("folder-pick").assertIsNotEnabled()
        assertEquals(listOf("/mnt/project"), picks)
        rule.runOnIdle { save.complete(null) }
        node("folder-picker").assertDoesNotExist()
    }

    @Test fun retryUsesFailedPathAndDoesNotSubmitTheParentOrReplayAFailedPick() {
        var attempts = 0
        var picked = 0
        var dismissed = 0
        val host = Host { path ->
            if (path == null) {
                listing("""{"path":"/","entries":[{"name":"child","path":"/child"}]}""")
            } else {
                assertEquals("/child", path)
                if (++attempts == 1) throw DshHttpException(500, "private server detail")
                listing("""{"path":"/child"}""")
            }
        }
        rule.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceFolderPicker(host, en, { dismissed++ }, { picked++; "Not saved" }, { error("Sign-in") })
            }
        }
        node("folder-child-child").performClick()
        node("folder-error").assertTextEquals(en.remoteDirectoryErrUnreadable)
        node("folder-pick").assertIsNotEnabled()
        node("folder-retry").performClick()
        node("folder-path").assertTextEquals("/child")
        node("folder-pick").performClick()
        node("folder-error").assertTextEquals("Not saved")
        node("folder-cancel").performClick()
        rule.runOnIdle {
            assertEquals(2, attempts)
            assertEquals(1, picked)
            assertEquals(1, dismissed)
        }
    }

    @Test fun aLateRefusalAfterHostChangeCannotExpireTheNewLogin() {
        var expired = 0
        val delayed = CompletableDeferred<Unit>()
        val started = CompletableDeferred<Unit>()
        var host by mutableStateOf(Host {
            started.complete(Unit)
            withContext(NonCancellable) { delayed.await() }
            throw DshHttpException(401, "stale")
        })
        rule.setContent {
            DshTheme(darkTheme = false) {
                WorkspaceFolderPicker(host, en, {}, { error("Unexpected pick") }, { expired++ })
            }
        }
        try {
            rule.waitUntil(5_000) { started.isCompleted }
            node("folder-pick").assertIsNotEnabled()
            rule.runOnIdle { host = Host { listing("""{"path":"/new"}""") } }
            node("folder-path").assertTextEquals("/new")
        } finally {
            rule.runOnIdle { delayed.complete(Unit) }
        }
        node("folder-pick").assertIsEnabled()
        assertEquals(0, expired)
        rule.runOnIdle { host = Host { throw DshHttpException(403, "current") } }
        node("folder-error").assertTextEquals(en.stateEngineAuthFailed)
        node("folder-retry").assertDoesNotExist()
        node("folder-pick").assertIsNotEnabled()
        node("folder-cancel").assertIsEnabled()
        assertEquals(1, expired)
    }
}
