package io.github.kouzakiumi.dsh_pocket.settings

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import io.github.kouzakiumi.dsh_pocket.core.design.DshTheme
import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class PluginControlsComposeTest {
    @get:Rule val compose = createComposeRule()
    private val strings = L10n.forTag("en")

    @Test fun formBlocksEmptyInputAndSubmitsOnlyTheChosenFields() {
        val raw = Json.parseToJsonElement("""{"v":2,"type":"form","submit":"save","children":[
            {"type":"textField","label":"Name","bind":"data.name","required":true},
            {"type":"toggle","label":"Enable","bind":"data.active"}
        ]}""").jsonObject
        val tree = pluginTree(raw, strings)
        val sent = mutableListOf<PluginControlAction>()
        compose.setContent {
            val jobs = rememberCoroutineScope()
            val drafts = remember { PluginDrafts(JsonNull, strings, jobs) { action, _ -> sent.add(action) } }
            DshTheme(darkTheme = false) { PluginControl(tree, drafts) }
        }
        compose.onNodeWithTag("submit:view").performClick()
        compose.onNodeWithText(strings.plugInputRequired).assertExists()
        compose.runOnIdle { assertTrue(sent.isEmpty()) }
        compose.onNodeWithTag("input:data.name").performTextInput("A")
        compose.onNodeWithTag("input:data.active").assertIsOff().performClick().assertIsOn()
        compose.onNodeWithTag("submit:view").performClick()
        compose.runOnIdle {
            assertEquals("save", sent.single().id)
            val values = sent.single().args.nested("values")
            assertEquals("A", values.field("data.name"))
            assertTrue(values.flag("data.active"))
        }
    }
}
