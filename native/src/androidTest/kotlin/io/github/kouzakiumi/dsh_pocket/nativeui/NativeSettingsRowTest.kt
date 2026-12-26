package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.pm.ApplicationInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.test.InstrumentationTestCase
import android.text.TextUtils
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.LinearLayout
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

    fun testScheduleDraftSendsOnlyEditsAndSurvivesLateEcho() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events = mutableListOf<Pair<String, Any>>()
        fun bind(id: String, value: String, enabled: Boolean = true) {
            row.bind(mapOf("id" to id, "title" to "任务", "kind" to "draft", "value" to value,
                "enabled" to enabled, "maxChars" to 4, "multiline" to true), theme) { key, text -> events.add(key to text) }
        }
        bind("prompt", "初始化不应截断")
        val edit = row.activeEditText!!
        assertEquals("初始化不应截断", edit.text.toString())
        assertTrue(events.isEmpty())
        assertNull(row.activeSaveButton)
        edit.setText("早\n报😀多")
        assertEquals(listOf("prompt" to "早\n报😀"), events)
        edit.setSelection(1)
        bind("prompt", "早")
        assertSame(edit, row.activeEditText)
        assertEquals("早\n报😀", edit.text.toString())
        assertEquals(1, edit.selectionStart)
        bind("prompt", "早", false)
        assertFalse(edit.isEnabled)
        edit.setText("迟到")
        bind("title", "新任务")
        edit.setText("旧任务")
        val replacement = row.activeEditText!!
        assertEquals("新任务", replacement.text.toString())
        row.dispose()
        replacement.setText("已销毁")
        assertEquals(1, events.size)
    }

    fun testPresetDraftFollowsGeneratedIdUntilFirstEdit() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val form = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val name = NativeSettingsRow(context)
        val row = NativeSettingsRow(context)
        form.addView(name)
        form.addView(row)
        val events = mutableListOf<Pair<String, Any>>()
        fun bind(id: String, value: String, follow: Boolean? = true) {
            row.bind(mapOf("id" to id, "title" to "ID", "kind" to "draft", "value" to value, "enabled" to true,
                "followUntilEdited" to follow), theme) { key, text -> events.add(key to text) }
        }
        name.bind(mapOf("id" to "name", "title" to "名称", "kind" to "draft", "value" to "", "enabled" to true), theme) { key, text ->
            events.add(key to text)
        }
        val nameEdit = name.activeEditText!!
        bind("preset-id", "")
        val edit = row.activeEditText!!

        // Following: each derived value lands silently, without stealing the name field's focus.
        assertTrue(nameEdit.requestFocus())
        nameEdit.setText("My Agent")
        assertEquals(listOf("name" to "My Agent"), events)
        bind("preset-id", "my-agent")
        assertSame(edit, row.activeEditText)
        assertEquals("my-agent", edit.text.toString())
        assertEquals(edit.text.length, edit.selectionEnd)
        bind("preset-id", "my-agent-2")
        assertEquals("my-agent-2", edit.text.toString())
        assertEquals(listOf("name" to "My Agent"), events)
        assertTrue(nameEdit.isFocused)
        assertFalse(edit.isFocused)

        // The first local edit, including IME composing, wins over every later render.
        assertTrue(edit.requestFocus())
        val input = edit.onCreateInputConnection(EditorInfo())!!
        edit.setSelection(edit.text.length)
        assertTrue(input.setComposingText("x", 1))
        assertEquals("my-agent-2x", edit.text.toString())
        assertEquals("preset-id" to "my-agent-2x", events.last())
        val sent = events.size
        val composingStart = BaseInputConnection.getComposingSpanStart(edit.text)
        val composingEnd = BaseInputConnection.getComposingSpanEnd(edit.text)
        assertTrue(composingStart in 0 until composingEnd)
        val selection = edit.selectionStart to edit.selectionEnd
        bind("preset-id", "my-agent")
        bind("preset-id", "my-agent-3")
        // Dart stops following after the edit: still the same input, nothing replaced.
        bind("preset-id", "my-agent-3", follow = false)
        bind("preset-id", "my-agent-4", follow = null)
        assertSame(edit, row.activeEditText)
        assertEquals("my-agent-2x", edit.text.toString())
        assertEquals(selection, edit.selectionStart to edit.selectionEnd)
        assertEquals(composingStart, BaseInputConnection.getComposingSpanStart(edit.text))
        assertEquals(composingEnd, BaseInputConnection.getComposingSpanEnd(edit.text))
        assertEquals(sent, events.size)
        assertTrue(input.finishComposingText())

        // Another preset is a new identity: it follows again until edited there.
        bind("other-id", "other")
        val fresh = row.activeEditText!!
        assertEquals("other", fresh.text.toString())
        bind("other-id", "other-2")
        assertEquals("other-2", fresh.text.toString())
        assertEquals(sent, events.size)

        // Without the flag a draft keeps its original behavior: a re-render never replaces the input.
        bind("plain-id", "plain", follow = null)
        val plain = row.activeEditText!!
        bind("plain-id", "plain-2", follow = null)
        assertEquals("plain", plain.text.toString())
        assertEquals(sent, events.size)

        // Only a draft may follow, and only with a boolean.
        assertNotNull(NativeSettingsRowModel.parse(mapOf("id" to "a", "title" to "A", "kind" to "text", "value" to "",
            "enabled" to true, "followUntilEdited" to false)))
        assertNull(NativeSettingsRowModel.parse(mapOf("id" to "a", "title" to "A", "kind" to "draft", "value" to "",
            "enabled" to true, "followUntilEdited" to "yes")))
        assertNull(NativeSettingsRowModel.parse(mapOf("id" to "a", "title" to "A", "kind" to "text", "value" to "",
            "enabled" to true, "followUntilEdited" to true)))
        row.dispose()
        name.dispose()
    }

    fun testNotoSettingsBaselinesAndRowReuse() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val density = context.resources.displayMetrics.density
        val face = NativeBundledFont.load(instrumentation.context.assets, NativeBundledFont.NOTO_SANS_SC) {
            it.substringAfterLast('/')
        }
        fun bind(title: String, detail: String, font: Typeface?) {
            row.bind(mapOf("id" to "theme", "kind" to "action", "enabled" to true, "title" to title, "detail" to detail),
                theme, null, font) { _, _ -> }
            row.measure(View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        }
        bind("主题", "极夜终端 · 跟随系统", face)
        val title = row.titleView
        val detail = row.detailView
        assertSame(face, title.typeface)
        assertFalse(title.includeFontPadding)
        assertFalse(detail.includeFontPadding)
        val distance = detail.top + detail.baseline - title.top - title.baseline
        assertTrue(distance > 0 && distance <= 1.65f * title.textSize)
        val twoLines = row.height
        assertTrue(twoLines >= 64 * density - 1)
        bind("主题", "这是会换行的中文说明。".repeat(12), face)
        assertTrue(row.height > twoLines)
        bind("Google One", "", null)
        assertEquals(View.GONE, detail.visibility)
        assertNotSame(face, title.typeface)
        assertTrue(row.height >= 52 * density - 1 && row.height < twoLines)
        row.dispose()
    }

    fun testLineageMeasuredLinesSemanticsAndReuse() = runTestOnUiThread {
        val base = instrumentation.targetContext
        for (scale in listOf(1f, 1.6f)) {
            val config = Configuration(base.resources.configuration).apply { fontScale = scale }
            val context = ContextThemeWrapper(base.createConfigurationContext(config), android.R.style.Theme_Material_Light)
            val row = NativeSettingsRow(context)
            val title = "↳ " + "很长的子任务标题".repeat(8)
            val detail = "运行中 · 可继续 · 47 秒 · 3 个子代理 · kimi-k3.2-flash"
            val full = "$title · $detail · workbuddy / kimi-k3.2-flash"
            val data = mapOf("id" to "child-1", "kind" to "action", "title" to title, "detail" to detail,
                "enabled" to true, "semanticLabel" to full)
            fun layoutRow() {
                val width = (288 * context.resources.displayMetrics.density).toInt()
                row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                row.layout(0, 0, width, row.measuredHeight)
            }
            row.bind(data + ("style" to "lineage"), theme) { _, _ -> }
            layoutRow()
            assertEquals(1, row.titleView.lineCount)
            assertEquals(1, row.detailView.lineCount)
            assertEquals(TextUtils.TruncateAt.MIDDLE, row.detailView.ellipsize)
            assertEquals(full, row.headerRow.contentDescription.toString())
            row.bind(data, theme) { _, _ -> }
            layoutRow()
            assertTrue(row.titleView.lineCount > 1)
            assertNull(row.detailView.ellipsize)
            row.dispose()
        }
    }

    fun testChannelToggleWaitsForHostAndRejectsBusyPicks() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events = mutableListOf<Pair<String, Any>>()
        fun bind(checked: Boolean, enabled: Boolean) {
            row.bind(mapOf("id" to "channel-row-ds", "kind" to "toggle", "title" to "DeepSeek",
                "enabled" to enabled, "value" to checked, "awaitConfirmation" to true), theme) { id, value ->
                events.add(id to value)
            }
        }
        bind(false, true)
        row.headerRow.performClick()
        assertFalse(row.headerRow.createAccessibilityNodeInfo().isChecked)
        bind(false, false)
        row.headerRow.performClick()
        bind(true, true)
        row.headerRow.performClick()
        assertTrue(row.headerRow.createAccessibilityNodeInfo().isChecked)
        row.dispose()
        row.headerRow.performClick()
        assertEquals(listOf("channel-row-ds" to true, "channel-row-ds" to false), events)
    }

    fun testPermissionRadioWaitsForConfirmedSelection() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events = mutableListOf<Pair<String, Any>>()
        fun bind(checked: Boolean, enabled: Boolean) {
            row.bind(
                mapOf("id" to "preset", "kind" to "radio", "title" to "Full", "enabled" to enabled, "value" to checked),
                theme,
            ) { id, value -> events.add(id to value) }
        }
        bind(false, true)
        row.headerRow.performClick()
        val node = row.headerRow.createAccessibilityNodeInfo()
        assertEquals(RadioButton::class.java.name, node.className)
        assertFalse(node.isChecked)
        bind(true, true)
        assertTrue(row.headerRow.createAccessibilityNodeInfo().isChecked)
        row.headerRow.performClick()
        bind(false, false)
        row.headerRow.performClick()
        assertEquals(listOf("preset" to true), events)
        row.dispose()
    }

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

    fun testMultilinePersonaRequiresExplicitSaveAndPreservesNewlines() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val values = mutableListOf<Any>()
        row.bind(mapOf(
            "id" to "persona", "title" to "Persona", "kind" to "text",
            "multiline" to true, "value" to "Start", "enabled" to true,
        ), theme) { _, value -> values.add(value) }
        row.headerRow.performClick()
        val edit = row.activeEditText!!
        assertTrue(edit.maxLines > 1)
        assertTrue(edit.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0)
        edit.setText("First\nSecond")
        assertTrue(values.isEmpty())
        row.activeSaveButton!!.performClick()
        assertEquals(listOf("First\nSecond"), values)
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
        row.bind(numberRow("3"), theme, null, Typeface.SERIF) { id, value -> events.add(id to value) }
        assertSame(edit, row.activeEditText)
        assertEquals("4", row.activeEditText!!.text.toString())
        assertEquals(Typeface.SERIF, edit.typeface)
        assertEquals(Typeface.SERIF, row.titleView.typeface)
        row.bind(numberRow("3"), theme) { id, value -> events.add(id to value) }
        assertSame(edit, row.activeEditText)
        assertEquals("4", edit.text.toString())
        assertFalse(Typeface.SERIF == edit.typeface)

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

    fun testHubIconTintDetailColorSemanticLabelSearchOverviewAndRebind() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events = mutableListOf<Pair<String, Any>>()
        val density = context.resources.displayMetrics.density
        val accentTint = 0xFFEA580CL
        val detailTint = 0xFFDC2626L

        // Normal hub row with icon, tint, detailColor, and semanticLabel override.
        row.bind(
            mapOf(
                "id" to "perm",
                "title" to "权限",
                "detail" to "完全权限",
                "kind" to "action",
                "enabled" to true,
                "icon" to 0xE123,
                "tint" to accentTint,
                "detailColor" to detailTint,
                "semanticLabel" to "默认权限：完全权限",
            ),
            theme,
            Typeface.DEFAULT,
        ) { id, value -> events.add(id to value) }
        assertEquals(View.VISIBLE, row.iconBadge.visibility)
        assertEquals(String(Character.toChars(0xE123)), row.iconView.text.toString())
        assertEquals(accentTint.toInt(), row.iconView.currentTextColor)
        assertEquals(detailTint.toInt(), row.detailView.currentTextColor)
        assertEquals("默认权限：完全权限", row.headerRow.contentDescription.toString())
        assertEquals(Typeface.DEFAULT, row.iconView.typeface)
        assertTrue(row.headerRow.background == null)
        row.headerRow.performClick()
        assertEquals(listOf("perm" to true), events)

        // Without an icon typeface, icon badge stays hidden and re-binding with one reveals it.
        row.bind(
            mapOf(
                "id" to "perm",
                "title" to "权限",
                "detail" to "完全权限",
                "kind" to "action",
                "enabled" to true,
                "icon" to 0xE123,
                "tint" to accentTint,
            ),
            theme,
            null,
        ) { id, value -> events.add(id to value) }
        assertEquals(View.GONE, row.iconBadge.visibility)
        row.bind(
            mapOf(
                "id" to "perm",
                "title" to "权限",
                "detail" to "完全权限",
                "kind" to "action",
                "enabled" to true,
                "icon" to 0xE123,
                "tint" to accentTint,
            ),
            theme,
            Typeface.MONOSPACE,
        ) { id, value -> events.add(id to value) }
        assertEquals(View.VISIBLE, row.iconBadge.visibility)
        assertEquals(Typeface.MONOSPACE, row.iconView.typeface)

        // Search capsule style: rounded capsule fill, no trailing chevron, single-line title.
        events.clear()
        row.bind(
            mapOf(
                "id" to "search",
                "title" to "搜索设置",
                "kind" to "action",
                "enabled" to true,
                "icon" to 0xE456,
                "style" to "search",
                "semanticLabel" to "打开设置搜索",
            ),
            theme,
            Typeface.DEFAULT,
        ) { id, value -> events.add(id to value) }
        val capsule = row.headerRow.background as GradientDrawable
        assertEquals(24f * density, capsule.cornerRadius, 1.5f)
        assertEquals("search", row.rowStyle)
        assertEquals(1, row.titleView.maxLines)
        assertEquals(TextUtils.TruncateAt.END, row.titleView.ellipsize)
        assertEquals(View.VISIBLE, row.iconBadge.visibility)
        assertNull(row.iconBadge.background)
        assertEquals("打开设置搜索", row.headerRow.contentDescription.toString())
        assertEquals(Button::class.java.name, row.headerRow.createAccessibilityNodeInfo().className)
        row.headerRow.performClick()
        assertEquals(listOf("search" to true), events)

        // Overview style: prominent avatar badge, bold larger title, cleared capsule background.
        events.clear()
        row.bind(
            mapOf(
                "id" to "account",
                "title" to "DeepSeek 账号",
                "detail" to "余额 ¥12.34",
                "kind" to "action",
                "enabled" to true,
                "icon" to 0xE789,
                "tint" to Color.BLUE,
                "detailColor" to Color.RED,
                "style" to "overview",
            ),
            theme,
            Typeface.DEFAULT,
        ) { id, value -> events.add(id to value) }
        assertEquals("overview", row.rowStyle)
        assertNull(row.headerRow.background)
        assertEquals(View.VISIBLE, row.iconBadge.visibility)
        assertTrue(row.iconBadge.background is GradientDrawable)
        assertTrue(row.titleView.typeface.isBold)
        assertEquals(Int.MAX_VALUE, row.titleView.maxLines)
        assertNull(row.titleView.ellipsize)
        assertEquals(Color.RED, row.detailView.currentTextColor)
        assertEquals("DeepSeek 账号, 余额 ¥12.34", row.headerRow.contentDescription.toString())
        row.headerRow.performClick()
        assertEquals(listOf("account" to true), events)

        // Re-binding back to a plain non-hub row clears icon, style, and detailColor.
        row.bind(
            mapOf("id" to "plain", "title" to "普通项", "detail" to "说明", "kind" to "action", "enabled" to true),
            theme,
        ) { id, value -> events.add(id to value) }
        assertNull(row.rowStyle)
        assertEquals(View.GONE, row.iconBadge.visibility)
        assertFalse(row.titleView.typeface.isBold)
        assertEquals(Color.DKGRAY, row.detailView.currentTextColor)
        row.dispose()
    }

    fun testHubRowRtlLargeFontAndInvalidFields() = runTestOnUiThread {
        val base = instrumentation.targetContext
        val scaledConfig = Configuration(base.resources.configuration).apply { fontScale = 2.0f }
        val scaledContext = object : ContextThemeWrapper(
            base.createConfigurationContext(scaledConfig),
            android.R.style.Theme_Light_NoTitleBar,
        ) {
            override fun getApplicationInfo() = ApplicationInfo(super.getApplicationInfo()).apply {
                flags = flags or ApplicationInfo.FLAG_SUPPORTS_RTL
            }
        }
        val row = NativeSettingsRow(scaledContext)
        row.layoutDirection = View.LAYOUT_DIRECTION_RTL
        val density = scaledContext.resources.displayMetrics.density

        row.bind(
            mapOf(
                "id" to "overview",
                "title" to "账户与余额概览（很长标题用于窄屏大字换行测试）",
                "detail" to "当前引擎运行中，点击查看详情",
                "kind" to "action",
                "enabled" to true,
                "icon" to 0xE222,
                "tint" to Color.GREEN,
                "style" to "overview",
            ),
            theme,
            Typeface.DEFAULT,
        ) { _, _ -> }
        row.measure(
            View.MeasureSpec.makeMeasureSpec((320 * density).toInt(), View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        row.layout(0, 0, row.measuredWidth, row.measuredHeight)
        assertEquals(View.LAYOUT_DIRECTION_RTL, row.layoutDirection)
        assertTrue(row.measuredHeight > (84 * density).toInt())

        val badRows = listOf(
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "icon" to 0),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "icon" to "bad"),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "icon" to 0x110000),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "tint" to -1L),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "tint" to 0x100000000L),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "detailColor" to "red"),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "semanticLabel" to 123),
            mapOf("id" to "a", "title" to "A", "kind" to "action", "enabled" to true, "style" to "banner"),
        )
        for (bad in badRows) {
            try {
                row.bind(bad, theme, Typeface.DEFAULT) { _, _ -> }
                fail("Expected IllegalArgumentException for $bad")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
        row.dispose()
    }

    fun testInfoRowReadOnlyMonoLongTextAndRebind() = runTestOnUiThread {
        val context = ContextThemeWrapper(instrumentation.targetContext, android.R.style.Theme_Material_Light)
        val row = NativeSettingsRow(context)
        val events = mutableListOf<Pair<String, Any>>()
        val longDetail = "diag/" + "segment_".repeat(18) + "end.log"

        row.bind(
            mapOf(
                "id" to "diag-path",
                "title" to "日志文件路径",
                "detail" to longDetail,
                "selectable" to true,
                "kind" to "info",
                "mono" to true,
                "enabled" to false,
            ),
            theme,
        ) { id, value -> events.add(id to value) }
        assertEquals(1f, row.headerRow.alpha, 0.001f)
        assertFalse(row.headerRow.isEnabled)
        assertFalse(row.headerRow.isClickable)
        assertEquals(View.GONE, row.headerRow.getChildAt(2).visibility)
        assertEquals(Typeface.MONOSPACE, row.detailView.typeface)
        assertEquals(Int.MAX_VALUE, row.detailView.maxLines)
        assertNull(row.detailView.ellipsize)
        assertTrue(row.detailView.isTextSelectable)
        assertEquals(longDetail, row.detailView.text.toString())
        assertEquals("日志文件路径, $longDetail", row.headerRow.contentDescription.toString())
        row.headerRow.performClick()
        assertTrue(events.isEmpty())

        // Re-binding plain info with omitted enabled/mono restores normal typeface.
        row.bind(
            mapOf(
                "id" to "version",
                "title" to "版本",
                "detail" to "2.3.13",
                "kind" to "info",
            ),
            theme,
        ) { id, value -> events.add(id to value) }
        assertEquals(1f, row.headerRow.alpha, 0.001f)
        assertFalse(row.headerRow.isClickable)
        assertFalse(row.detailView.isTextSelectable)
        assertTrue(row.detailView.typeface !== Typeface.MONOSPACE)

        // Re-binding back to an action row restores trailing container and clickability.
        row.bind(
            mapOf(
                "id" to "act",
                "title" to "打开",
                "kind" to "action",
                "enabled" to true,
            ),
            theme,
        ) { id, value -> events.add(id to value) }
        assertEquals(View.VISIBLE, row.headerRow.getChildAt(2).visibility)
        assertTrue(row.headerRow.isClickable)
        row.headerRow.performClick()
        assertEquals(listOf("act" to true), events)

        try {
            row.bind(
                mapOf("id" to "bad", "title" to "Bad", "kind" to "info", "mono" to "yes"),
                theme,
            ) { _, _ -> }
            fail("Expected IllegalArgumentException for non-boolean mono")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
        row.dispose()
    }
}
