package io.github.kouzakiumi.dsh_pocket.nativeui

import android.graphics.Color
import android.test.InstrumentationTestCase
import android.view.ContextThemeWrapper
import android.view.View
import android.widget.RadioButton
import android.widget.Switch

@Suppress("DEPRECATION")
class NativeSettingsRowTest : InstrumentationTestCase() {
    private val theme = mapOf(
        "bg" to 0xFFF4F5F7L,
        "card" to Color.WHITE,
        "fg" to Color.BLACK,
        "muted" to Color.DKGRAY,
        "accent" to Color.BLUE,
        "divider" to Color.LTGRAY,
    )

    fun testToggleActionChoiceAndRebindCallbackGuard() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events1 = mutableListOf<Pair<String, Any>>()
        val events2 = mutableListOf<Pair<String, Any>>()

        // Toggle row
        row.bind(
            mapOf("id" to "sug", "title" to "推荐卡片", "detail" to "启动页展示", "kind" to "toggle", "enabled" to true, "value" to true),
            theme,
        ) { id, value -> events1.add(id to value) }
        val toggleNode = row.headerRow.createAccessibilityNodeInfo()
        assertEquals(Switch::class.java.name, toggleNode.className)
        assertTrue(toggleNode.isChecked)

        // Re-bind replaces callback cleanly (old lambda must not fire).
        row.bind(
            mapOf("id" to "sug", "title" to "推荐卡片", "kind" to "toggle", "enabled" to true, "value" to true),
            theme,
        ) { id, value -> events2.add(id to value) }
        row.headerRow.performClick()
        assertTrue(events1.isEmpty())
        assertEquals(listOf("sug" to false), events2)

        row.headerRow.performClick()
        assertEquals(listOf("sug" to false, "sug" to true), events2)

        // Disabled row suppresses callbacks.
        events2.clear()
        row.bind(
            mapOf("id" to "sug", "title" to "推荐卡片", "kind" to "toggle", "enabled" to false, "value" to false),
            theme,
        ) { id, value -> events2.add(id to value) }
        row.headerRow.performClick()
        assertTrue(events2.isEmpty())

        // Action row emits true.
        row.bind(
            mapOf("id" to "open", "title" to "打开网页", "kind" to "action", "enabled" to true),
            theme,
        ) { id, value -> events2.add(id to value) }
        row.headerRow.performClick()
        assertEquals(listOf("open" to true), events2)

        // Choice row expands inline, supports selection and reset.
        events2.clear()
        row.bind(
            mapOf(
                "id" to "mode",
                "title" to "折叠时机",
                "kind" to "choice",
                "enabled" to true,
                "options" to listOf("自动", "从不"),
                "value" to 0,
                "saveLabel" to "保存",
                "resetLabel" to "恢复默认",
                "cancelLabel" to "取消",
                "modified" to true,
            ),
            theme,
        ) { id, value -> events2.add(id to value) }
        row.headerRow.performClick()
        val opt1 = row.editorContainer.findViewWithTag<View>("option-1")!!
        assertEquals(RadioButton::class.java.name, opt1.createAccessibilityNodeInfo().className)
        opt1.performClick()
        assertEquals(listOf("mode" to 1), events2)
        assertEquals(View.GONE, row.editorContainer.visibility)

        events2.clear()
        row.headerRow.performClick()
        opt1.performClick()
        assertTrue(events2.isEmpty())
        row.activeResetButton!!.performClick()
        assertEquals(listOf("mode" to mapOf("reset" to true)), events2)
        row.dispose()
    }

    fun testNumberAndTextPreserveDraftAcrossRebindAndRejectInvalidInputs() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events = mutableListOf<Pair<String, Any>>()

        fun numberRow(value: String, modified: Boolean = true) = mapOf(
            "id" to "uploads",
            "title" to "并发上传",
            "kind" to "number",
            "enabled" to true,
            "value" to value,
            "min" to 1,
            "max" to 5,
            "integer" to true,
            "saveLabel" to "保存",
            "resetLabel" to "重置",
            "cancelLabel" to "取消",
            "modified" to modified,
        )

        row.bind(numberRow("2"), theme) { id, value -> events.add(id to value) }
        row.headerRow.performClick()
        val edit = row.activeEditText!!
        edit.setText("4")

        // Re-binding same (id, kind) preserves the in-progress draft.
        row.bind(numberRow("3"), theme) { id, value -> events.add(id to value) }
        assertEquals("4", row.activeEditText!!.text.toString())

        // Out-of-range / decimal input disables Save and emits nothing.
        for (bad in listOf("", "abc", "2.5", "0", "6")) {
            edit.setText(bad)
            assertFalse("Expected Save disabled for '$bad'", row.activeSaveButton!!.isEnabled)
            row.activeSaveButton!!.performClick()
            assertTrue(events.isEmpty())
        }

        edit.setText("5")
        assertTrue(row.activeSaveButton!!.isEnabled)
        row.activeSaveButton!!.performClick()
        assertEquals(listOf("uploads" to "5"), events)
        assertEquals(View.GONE, row.editorContainer.visibility)

        // Text editing saves draft and Cancel discards without callback.
        events.clear()
        row.bind(
            mapOf(
                "id" to "note",
                "title" to "备注",
                "kind" to "text",
                "enabled" to true,
                "value" to "旧值",
                "saveLabel" to "保存",
                "resetLabel" to "重置",
                "cancelLabel" to "取消",
                "modified" to false,
            ),
            theme,
        ) { id, value -> events.add(id to value) }
        row.headerRow.performClick()
        row.activeEditText!!.setText("临时")
        row.activeCancelButton!!.performClick()
        assertTrue(events.isEmpty())

        row.headerRow.performClick()
        row.activeEditText!!.setText("新值")
        row.activeSaveButton!!.performClick()
        assertEquals(listOf("note" to "新值"), events)

        // Malformed row throws and dispose blocks late callbacks.
        try {
            row.bind(mapOf("id" to "x", "title" to "x", "kind" to "choice", "enabled" to true, "options" to listOf("a"), "value" to 5), theme) { _, _ -> }
            fail("Expected IllegalArgumentException for out-of-bounds choice index")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }

        events.clear()
        row.dispose()
        row.headerRow.performClick()
        assertTrue(events.isEmpty())
    }
}
