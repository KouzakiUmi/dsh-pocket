@file:Suppress("DEPRECATION")

package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ContextThemeWrapper
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputContentInfo
import android.content.ClipDescription
import android.test.InstrumentationTestCase
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt

class NativeComposerEditorTest : InstrumentationTestCase() {

    private fun baseModel(
        viewEpoch: Int = 1,
        revision: Int = 1,
        externalRevision: Int = 1,
        ackInputSeq: Int = 0,
        text: String = "",
        selectionBase: Int = text.length,
        selectionExtent: Int = text.length,
        composingStart: Int = -1,
        composingEnd: Int = -1,
        hint: String = "给 DSH 发消息…",
        readOnly: Boolean = false,
        focused: Boolean = false,
        focusRequest: Int = 0,
        maxLines: Int = 6,
        expands: Boolean = false,
        fontSize: Float = 15f,
        lineHeight: Float = 1.45f,
        verticalPadding: Float = 7.125f,
        contentMimeTypes: List<String> = listOf("image/png", "image/jpeg", "image/gif", "image/webp"),
    ): Map<String, Any?> = mapOf(
        "viewEpoch" to viewEpoch,
        "revision" to revision,
        "externalRevision" to externalRevision,
        "ackInputSeq" to ackInputSeq,
        "text" to text,
        "selectionBase" to selectionBase,
        "selectionExtent" to selectionExtent,
        "composingStart" to composingStart,
        "composingEnd" to composingEnd,
        "hint" to hint,
        "readOnly" to readOnly,
        "focused" to focused,
        "focusRequest" to focusRequest,
        "maxLines" to maxLines,
        "expands" to expands,
        "fontSize" to fontSize,
        "lineHeight" to lineHeight,
        "verticalPadding" to verticalPadding,
        "textColor" to 0xFF111827L,
        "hintColor" to 0xFF6B7280L,
        "cursorColor" to 0xFF2563EBL,
        "contentMimeTypes" to contentMimeTypes,
    )

    private fun lightContext(fontScale: Float = 1f): ContextThemeWrapper {
        val base = instrumentation.targetContext
        val config = Configuration(base.resources.configuration).apply { this.fontScale = fontScale }
        return ContextThemeWrapper(
            base.createConfigurationContext(config),
            android.R.style.Theme_Light_NoTitleBar,
        )
    }

    private fun Float.scaledPx(context: Context): Float = this * context.resources.displayMetrics.density

    fun testTextWatcherComposingMultilineAndSelectionEmitOrderedSnapshots() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val editor = NativeComposerEditor(lightContext(), { m, a -> calls.add(m to a) })
        try {
            editor.render(baseModel())
            assertTrue("initial programmatic render must not emit an edit", calls.isEmpty())

            val outAttrs = EditorInfo()
            val ic = editor.editText.onCreateInputConnection(outAttrs)
            assertNotNull(ic)
            ic!!
            assertEquals(InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION)
            assertTrue((outAttrs.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE) != 0)
            assertEquals(EditorInfo.IME_ACTION_NONE, outAttrs.imeOptions and EditorInfo.IME_MASK_ACTION)
            assertTrue(outAttrs.contentMimeTypes?.contains("image/webp") == true)

            ic.setComposingText("n", 1)
            val afterFirst = calls.filter { it.first == "edit" }
            assertTrue(afterFirst.isNotEmpty())
            assertEquals("n", afterFirst.last().second["text"])
            assertEquals(0, afterFirst.last().second["composingStart"])
            assertEquals(1, afterFirst.last().second["composingEnd"])

            ic.setComposingText("ni", 1)
            val afterComposing = calls.filter { it.first == "edit" }.last().second
            assertEquals("ni", afterComposing["text"])
            assertEquals(0, afterComposing["composingStart"])
            assertEquals(2, afterComposing["composingEnd"])
            // InputConnection.commitText replaces an active composing region by contract.
            // Finish composing first so "ni" stays in the draft before committing multiline text.
            ic.finishComposingText()
            ic.commitText("好\n世界", 1)
            val edits = calls.filter { it.first == "edit" }
            val seqs = edits.map { it.second["inputSeq"] as Int }
            assertEquals(seqs.sorted(), seqs)
            assertEquals(seqs.toSet().size, seqs.size)
            val last = edits.last().second
            assertEquals("ni好\n世界", last["text"])
            assertEquals(-1, last["composingStart"])
            assertEquals(-1, last["composingEnd"])
            assertEquals("ni好\n世界".length, last["selectionBase"])

            val beforeMove = calls.size
            ic.setSelection(2, 4)
            assertTrue("selection-only change emits an edit snapshot", calls.size > beforeMove)
            val selEvent = calls.filter { it.first == "edit" }.last().second
            assertEquals(2, selEvent["selectionBase"])
            assertEquals(4, selEvent["selectionExtent"])
        } finally {
            editor.dispose()
        }
    }

    fun testDynamicRenderKeepsLongPressSelectionAvailable() {
        val intent = Intent(instrumentation.targetContext, MessageTouchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        var editor: NativeComposerEditor? = null
        try {
            instrumentation.runOnMainSync {
                val created = NativeComposerEditor(activity, { _, _ -> })
                editor = created
                activity.setContentView(created)
            }
            instrumentation.waitForIdleSync()
            runTestOnUiThread {
                val target = checkNotNull(editor)
                target.render(baseModel())
                val density = target.resources.displayMetrics.density
                val width = (320 * density).toInt()
                val height = (120 * density).toInt()
                fun layout() {
                    target.measure(
                        View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                    )
                    target.layout(0, 0, width, height)
                }
                layout()
                target.render(
                    baseModel(
                        revision = 2,
                        externalRevision = 2,
                        text = "long press selection",
                        selectionBase = 0,
                        selectionExtent = 0,
                    ),
                )
                layout()

                assertEquals(
                    "selection hit region keeps horizontal padding",
                    (4 * density).roundToInt(),
                    target.editText.paddingStart,
                )
                assertTrue("composer remains long-clickable", target.editText.isLongClickable)
                assertTrue("composer keeps arbitrary text selection", target.editText.movementMethod.canSelectArbitrarily())
                assertTrue("composer can take touch focus", target.editText.requestFocus())
                assertTrue("composer has touch focus", target.editText.hasFocus())

                val down = MotionEvent.obtain(
                    0,
                    0,
                    MotionEvent.ACTION_DOWN,
                    target.editText.paddingStart + 24 * density,
                    target.editText.paddingTop + target.editText.paint.fontMetrics.descent,
                    0,
                )
                try {
                    assertTrue(target.editText.dispatchTouchEvent(down))
                    assertTrue("long click starts native selection", target.editText.performLongClick())
                    assertTrue("long click selects composer text", target.editText.hasSelection())
                } finally {
                    down.recycle()
                }
            }
        } finally {
            instrumentation.runOnMainSync {
                editor?.dispose()
                activity.finish()
            }
        }
    }

    fun testEchoRenderPreservesTextCursorSelectionAndComposing() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val editor = NativeComposerEditor(lightContext(), { m, a -> calls.add(m to a) })
        try {
            editor.render(baseModel())
            val ic = editor.editText.onCreateInputConnection(EditorInfo())!!
            ic.setComposingText("你好呀", 1)
            val compStart = BaseInputConnection.getComposingSpanStart(editor.editText.text)
            val compEnd = BaseInputConnection.getComposingSpanEnd(editor.editText.text)
            assertEquals(0, compStart)
            assertEquals(3, compEnd)

            val echo = baseModel(
                revision = 2,
                externalRevision = 1,
                ackInputSeq = calls.filter { it.first == "edit" }.last().second["inputSeq"] as Int,
                text = "你好呀",
                selectionBase = 99.coerceAtMost(3),
                selectionExtent = 3,
                composingStart = -1,
                composingEnd = -1,
            )
            val beforeEcho = calls.size
            editor.render(echo)
            assertEquals("echo render must not emit another edit", beforeEcho, calls.size)
            assertEquals("你好呀", editor.editText.text.toString())
            assertEquals("echo render must keep native cursor", compEnd, editor.editText.selectionEnd)
            assertEquals(compStart, BaseInputConnection.getComposingSpanStart(editor.editText.text))
            assertEquals(compEnd, BaseInputConnection.getComposingSpanEnd(editor.editText.text))

            // User moves cursor to offset 1; a lagging echo carrying offset 3 cannot yank it back.
            ic.setSelection(1, 1)
            assertEquals(1, editor.editText.selectionStart)
            val laggingEcho = baseModel(
                revision = 3,
                externalRevision = 1,
                ackInputSeq = 0,
                text = "你好呀",
                selectionBase = 3,
                selectionExtent = 3,
            )
            editor.render(laggingEcho)
            assertEquals(1, editor.editText.selectionStart)
        } finally {
            editor.dispose()
        }
    }

    fun testExternalRenderEpochRevisionGuardsAndProcessRestoreResync() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val editor = NativeComposerEditor(lightContext(), { m, a -> calls.add(m to a) })
        try {
            editor.render(baseModel(text = "old", selectionBase = 0, selectionExtent = 3))
            val beforeExternal = calls.size
            editor.render(
                baseModel(
                    revision = 5,
                    externalRevision = 2,
                    text = "xyz中文",
                    selectionBase = 1,
                    selectionExtent = 4,
                    composingStart = 1,
                    composingEnd = 4,
                ),
            )
            assertEquals("external render must not loop back as an edit", beforeExternal, calls.size)
            assertEquals("xyz中文", editor.editText.text.toString())
            assertEquals(1, editor.editText.selectionStart)
            assertEquals(4, editor.editText.selectionEnd)
            assertEquals(1, BaseInputConnection.getComposingSpanStart(editor.editText.text))
            assertEquals(4, BaseInputConnection.getComposingSpanEnd(editor.editText.text))

            // Same revision / older revision must be ignored.
            editor.render(baseModel(revision = 4, externalRevision = 99, text = "stale"))
            assertEquals("xyz中文", editor.editText.text.toString())

            // Retired epoch callbacks are rejected on native (old epoch model render is ignored).
            editor.render(baseModel(viewEpoch = 2, revision = 1, externalRevision = 1, text = "会话B草稿"))
            assertEquals("会话B草稿", editor.editText.text.toString())
            editor.render(baseModel(viewEpoch = 1, revision = 999, externalRevision = 999, text = "旧会话回写"))
            assertEquals("会话B草稿", editor.editText.text.toString())

            // Process restore / retry equivalent: fresh view renders current controller draft and acks.
            val restoredCalls = mutableListOf<Pair<String, Map<String, Any>>>()
            val restored = NativeComposerEditor(lightContext(), { m, a -> restoredCalls.add(m to a) })
            try {
                restored.render(
                    baseModel(
                        viewEpoch = 3,
                        revision = 1,
                        externalRevision = 1,
                        text = "恢复后的草稿",
                        // Dart draft restore collapses selection to text.length (end of draft).
                        selectionBase = "恢复后的草稿".length,
                        selectionExtent = "恢复后的草稿".length,
                    ),
                )
                assertEquals("恢复后的草稿", restored.editText.text.toString())
                assertEquals(6, restored.editText.selectionStart)
                assertEquals(6, restored.editText.selectionEnd)
                val ic = restored.editText.onCreateInputConnection(EditorInfo())!!
                ic.commitText("!", 1)
                val edit = restoredCalls.filter { it.first == "edit" }.last().second
                assertEquals(3, edit["viewEpoch"])
                assertEquals("恢复后的草稿!", edit["text"])
            } finally {
                restored.dispose()
            }
        } finally {
            editor.dispose()
        }
    }

    fun testReadOnlyBlocksImeHardwareAndPasteButKeepsSelection() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val editor = NativeComposerEditor(lightContext(), { m, a -> calls.add(m to a) })
        try {
            editor.render(baseModel(readOnly = true, text = "锁定草稿", selectionBase = 1, selectionExtent = 3))
            assertNull(editor.editText.onCreateInputConnection(EditorInfo()))
            assertEquals("锁定草稿", editor.editText.text.toString())
            assertEquals(1, editor.editText.selectionStart)
            assertEquals(3, editor.editText.selectionEnd)

            val downDel = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL)
            assertTrue(editor.editText.onKeyDown(KeyEvent.KEYCODE_DEL, downDel))
            val downEnter = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER)
            assertTrue(editor.editText.onKeyDown(KeyEvent.KEYCODE_ENTER, downEnter))
            assertTrue(editor.editText.onTextContextMenuItem(android.R.id.paste))
            assertTrue(editor.editText.onTextContextMenuItem(android.R.id.cut))
            assertEquals("锁定草稿", editor.editText.text.toString())

            editor.editText.requestFocus()
            assertTrue(editor.editText.hasFocus())
            editor.render(baseModel(revision = 2, readOnly = false, text = "锁定草稿", focused = true))
            assertTrue(editor.editText.hasFocus())
            assertEquals("unlock render is an echo and must keep the read-only selection", 1, editor.editText.selectionStart)
            assertEquals(3, editor.editText.selectionEnd)
            val ic = editor.editText.onCreateInputConnection(EditorInfo())
            assertNotNull(ic)
            ic!!.setSelection("锁定草稿".length, "锁定草稿".length)
            ic.commitText("解锁", 1)
            assertEquals("锁定草稿解锁", editor.editText.text.toString())
        } finally {
            editor.dispose()
        }
    }

    fun testContentInsertionMimeFilteringBytesPermissionAndInputConnection() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val editor = NativeComposerEditor(lightContext(), { m, a -> calls.add(m to a) })
        try {
            editor.render(baseModel(viewEpoch = 7, text = "图："))
            val pngBytes = byteArrayOf(137.toByte(), 80, 78, 71, 1, 2, 3)
            val ic = editor.editText.onCreateInputConnection(EditorInfo())!!
            var requestedCount = 0
            editor.editText.onCommitContentInternal = { info, flags ->
                editor.commitContent(
                    info,
                    flags,
                    openStream = { ByteArrayInputStream(pngBytes) },
                    requestPermission = { requestedCount++ },
                )
            }

            val info = InputContentInfo(
                Uri.parse("content://fake.image/png1"),
                ClipDescription("pic", arrayOf("image/png")),
            )
            val ok = ic.commitContent(info, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null)
            assertTrue(ok)
            assertEquals(1, requestedCount)
            val inserted = calls.filter { it.first == "contentInserted" }
            assertEquals(1, inserted.size)
            val payload = inserted.single().second
            assertEquals(7, payload["viewEpoch"])
            assertEquals("image/png", payload["mimeType"])
            assertEquals("content://fake.image/png1", payload["uri"])
            assertTrue(payload["data"] is ByteArray)
            assertEquals(pngBytes.size, (payload["data"] as ByteArray).size)

            // Disallowed mime never reaches Dart.
            val bmp = InputContentInfo(Uri.parse("content://fake/1"), ClipDescription("bmp", arrayOf("image/bmp")))
            assertFalse(ic.commitContent(bmp, InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION, null))
            assertEquals(1, calls.filter { it.first == "contentInserted" }.size)

            // Multi-mime description picks an allowed entry.
            val webp = InputContentInfo(
                Uri.parse("content://fake/webp"),
                ClipDescription("pic", arrayOf("text/plain", "image/webp")),
            )
            assertTrue(ic.commitContent(webp, 0, null))
            val insertedAfterWebp = calls.filter { it.first == "contentInserted" }
            assertEquals(2, insertedAfterWebp.size)
            assertEquals("image/webp", insertedAfterWebp.last().second["mimeType"])
        } finally {
            editor.dispose()
        }
    }

    fun testContentInsertionGrantFailureEmptyAndReadOnlyRejected() = runTestOnUiThread {
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        val editor = NativeComposerEditor(lightContext(), { m, a -> calls.add(m to a) })
        try {
            editor.render(baseModel())
            val info = InputContentInfo(
                Uri.parse("content://fake/empty"),
                ClipDescription("pic", arrayOf("image/jpeg")),
            )
            assertFalse(
                editor.commitContent(
                    info,
                    0,
                    openStream = { ByteArrayInputStream(ByteArray(0)) },
                    requestPermission = {},
                ),
            )
            assertFalse(
                editor.commitContent(
                    info,
                    InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION,
                    openStream = { ByteArrayInputStream(byteArrayOf(1)) },
                    requestPermission = { throw SecurityException("no grant") },
                ),
            )
            assertTrue(calls.isEmpty())

            editor.render(baseModel(revision = 2, readOnly = true))
            assertFalse(
                editor.commitContent(
                    info,
                    0,
                    openStream = { ByteArrayInputStream(byteArrayOf(1)) },
                    requestPermission = {},
                ),
            )
            assertTrue(calls.isEmpty())
        } finally {
            editor.dispose()
        }
    }

    fun testDynamicFontHintMaxLinesExpandsAndInvalidModels() = runTestOnUiThread {
        val context = lightContext()
        val editor = NativeComposerEditor(context, { _, _ -> })
        try {
            val density = context.resources.displayMetrics.density
            editor.render(baseModel(text = "多行", hint = "初始提示", maxLines = 4, fontSize = 15f, verticalPadding = 7f))
            assertEquals("初始提示", editor.editText.hint.toString())
            assertEquals(4, editor.editText.maxLines)
            assertEquals(15f * density, editor.editText.textSize, 0.5f)
            assertEquals(7f.scaledPx(context).roundToInt(), editor.editText.paddingTop)

            // Non-echo text change advances externalRevision; revision alone must not overwrite native text.
            editor.render(
                baseModel(
                    revision = 2,
                    externalRevision = 2,
                    text = "多行\n第二行",
                    hint = "放大提示",
                    maxLines = 2,
                    fontSize = 26f,
                    verticalPadding = 4f,
                ),
            )
            assertEquals("放大提示", editor.editText.hint.toString())
            assertEquals(2, editor.editText.maxLines)
            assertEquals(26f * density, editor.editText.textSize, 0.5f)
            assertEquals("多行\n第二行", editor.editText.text.toString())

            editor.render(baseModel(revision = 3, text = "多行\n第二行", expands = true, fontSize = 26f))
            assertEquals(Int.MAX_VALUE, editor.editText.maxLines)

            var threw = false
            try {
                editor.render(baseModel(revision = 4) + ("maxLines" to 0))
            } catch (_: IllegalArgumentException) {
                threw = true
            }
            assertTrue(threw)
            assertEquals("多行\n第二行", editor.editText.text.toString())
        } finally {
            editor.dispose()
        }
    }

    fun testFocusBridgeAndDisposeStopsAllCallbacks() {
        val intent = Intent(instrumentation.targetContext, MessageTouchActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = instrumentation.startActivitySync(intent)
        val calls = mutableListOf<Pair<String, Map<String, Any>>>()
        lateinit var editor: NativeComposerEditor
        try {
            instrumentation.runOnMainSync {
                editor = NativeComposerEditor(activity, { m, a -> calls.add(m to a) })
                activity.setContentView(editor)
            }
            instrumentation.waitForIdleSync()
            runTestOnUiThread {
                editor.render(baseModel(text = "focus", focused = false, focusRequest = 0))
                // User/native-initiated focus change emits a focus callback to Dart.
                assertTrue(editor.editText.requestFocus())
                assertTrue(calls.any { it.first == "focus" && it.second["focused"] == true })
                editor.editText.clearFocus()
                assertTrue(calls.any { it.first == "focus" && it.second["focused"] == false })

                // Model focus request focuses the native view; model blur clears it.
                editor.render(baseModel(revision = 2, text = "focus", focused = true, focusRequest = 1))
                assertTrue(editor.editText.hasFocus())

                editor.render(baseModel(revision = 3, text = "focus", focused = false, focusRequest = 1))
                assertFalse(editor.editText.hasFocus())

                editor.dispose()
                val countAtDispose = calls.size
                editor.editText.setText("after dispose")
                editor.render(baseModel(revision = 99, text = "should not apply"))
                assertEquals(countAtDispose, calls.size)
                assertEquals("after dispose", editor.editText.text.toString())
            }
            instrumentation.runOnMainSync { activity.finish() }
        } catch (t: Throwable) {
            try {
                editor.dispose()
            } catch (_: Throwable) {
            }
            throw t
        }
    }
}
