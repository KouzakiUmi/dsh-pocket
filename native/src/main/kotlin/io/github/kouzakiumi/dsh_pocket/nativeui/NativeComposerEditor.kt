package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.text.Editable
import android.text.InputType
import android.text.Selection
import android.text.SpanWatcher
import android.text.Spannable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.inputmethod.BaseInputConnection
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputContentInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import java.io.ByteArrayOutputStream
import java.io.InputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Multi-line chat composer state owned on Android. [externalRevision] advances only
 * for non-echo Dart changes, so replaying a native edit never touches the buffer,
 * cursor or IME composing span.
 */
internal data class NativeComposerEditorModel(
    val viewEpoch: Int,
    val revision: Int,
    val externalRevision: Int,
    val ackInputSeq: Int,
    val text: String,
    val selectionBase: Int,
    val selectionExtent: Int,
    val composingStart: Int,
    val composingEnd: Int,
    val hint: String,
    val readOnly: Boolean,
    val focused: Boolean,
    val focusRequest: Int,
    val maxLines: Int,
    val expands: Boolean,
    val fontSize: Float,
    val lineHeight: Float,
    val verticalPadding: Float,
    val textColor: Int,
    val hintColor: Int,
    val cursorColor: Int,
    val contentMimeTypes: List<String>,
) {
    companion object {
        const val MAX_TEXT_LENGTH = 1_000_000
        const val MAX_HINT_LENGTH = 4_096

        private fun color(raw: Any?): Int? = when (raw) {
            is Int -> raw
            is Long -> raw.takeIf { it in 0L..0xFFFF_FFFFL }?.toInt()
            else -> null
        }

        private fun intIn(data: Map<*, *>, key: String, range: IntRange): Int? =
            (data[key] as? Number)?.toInt()?.takeIf { it in range }

        fun parse(value: Any?): NativeComposerEditorModel? {
            val data = value as? Map<*, *> ?: return null
            val viewEpoch = intIn(data, "viewEpoch", 1..Int.MAX_VALUE) ?: return null
            val revision = intIn(data, "revision", 0..Int.MAX_VALUE) ?: return null
            val externalRevision = intIn(data, "externalRevision", 1..Int.MAX_VALUE) ?: return null
            val ackInputSeq = intIn(data, "ackInputSeq", 0..Int.MAX_VALUE) ?: return null
            val text = (data["text"] as? String)?.takeIf { it.length <= MAX_TEXT_LENGTH } ?: return null
            val textLength = text.length
            val selectionBase = intIn(data, "selectionBase", -1..textLength) ?: return null
            val selectionExtent = intIn(data, "selectionExtent", -1..textLength) ?: return null
            val composingStart = intIn(data, "composingStart", -1..textLength) ?: return null
            val composingEnd = intIn(data, "composingEnd", -1..textLength) ?: return null
            val hint = (data["hint"] as? String)?.takeIf { it.length <= MAX_HINT_LENGTH } ?: return null
            val readOnly = data["readOnly"] as? Boolean ?: return null
            val focused = data["focused"] as? Boolean ?: return null
            val focusRequest = intIn(data, "focusRequest", 0..Int.MAX_VALUE) ?: return null
            val maxLines = intIn(data, "maxLines", 1..200) ?: return null
            val expands = data["expands"] as? Boolean ?: return null
            val fontSize = (data["fontSize"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it in 6f..128f } ?: return null
            val lineHeight = (data["lineHeight"] as? Number)?.toFloat()?.takeIf { it.isFinite() && it in 0.8f..3f } ?: return null
            val verticalPadding = (data["verticalPadding"] as? Number)?.toFloat()
                ?.takeIf { it.isFinite() && it in 0f..64f } ?: return null
            val textColor = color(data["textColor"]) ?: return null
            val hintColor = color(data["hintColor"]) ?: return null
            val cursorColor = color(data["cursorColor"]) ?: return null
            val rawMimes = data["contentMimeTypes"] as? List<*> ?: return null
            if (rawMimes.size > 16) return null
            val mimes = ArrayList<String>(rawMimes.size)
            for (entry in rawMimes) {
                val mime = (entry as? String)?.takeIf { it.isNotBlank() && it.length <= 128 } ?: return null
                mimes.add(mime)
            }
            return NativeComposerEditorModel(
                viewEpoch = viewEpoch,
                revision = revision,
                externalRevision = externalRevision,
                ackInputSeq = ackInputSeq,
                text = text,
                selectionBase = selectionBase,
                selectionExtent = selectionExtent,
                composingStart = composingStart,
                composingEnd = composingEnd,
                hint = hint,
                readOnly = readOnly,
                focused = focused,
                focusRequest = focusRequest,
                maxLines = maxLines,
                expands = expands,
                fontSize = fontSize,
                lineHeight = lineHeight,
                verticalPadding = verticalPadding,
                textColor = textColor,
                hintColor = hintColor,
                cursorColor = cursorColor,
                contentMimeTypes = mimes,
            )
        }
    }

    /** Clamps selection/composing to [text] length; invalid selection falls back to end of draft. */
    internal fun normalizedSelection(): Pair<Int, Int> {
        val len = text.length
        return if (selectionBase in 0..len && selectionExtent in 0..len) {
            selectionBase to selectionExtent
        } else {
            len to len
        }
    }

    internal fun normalizedComposing(): Pair<Int, Int> {
        val len = text.length
        return if (composingStart >= 0 && composingEnd > composingStart && composingEnd <= len) {
            composingStart to composingEnd
        } else {
            -1 to -1
        }
    }
}

/** Framework [EditText] with read-only input blocking and composing/selection hooks. */
internal class ComposerEditText(context: Context) : EditText(context) {
    var composerReadOnly: Boolean = false
    var allowedContentMimeTypes: List<String> = emptyList()
    var onCommitContentInternal: ((InputContentInfo, Int) -> Boolean)? = null
    var onEditingEvent: (() -> Unit)? = null
    private var editBatchDepth = 0

    init {
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        setSingleLine(false)
        setHorizontallyScrolling(false)
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        gravity = Gravity.TOP or Gravity.START
        background = null
        isVerticalScrollBarEnabled = false
        isHorizontalScrollBarEnabled = false
        movementMethod = ScrollingMovementMethod.getInstance()
        includeFontPadding = false
    }

    val inBatchEdit: Boolean
        get() = editBatchDepth > 0

    override fun onBeginBatchEdit() {
        editBatchDepth++
        super.onBeginBatchEdit()
    }

    override fun onEndBatchEdit() {
        super.onEndBatchEdit()
        if (editBatchDepth > 0) editBatchDepth--
        onEditingEvent?.invoke()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        onEditingEvent?.invoke()
    }

    private fun blocksKeyWhileReadOnly(keyCode: Int, event: KeyEvent): Boolean {
        if (!composerReadOnly) return false
        if (keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL ||
            keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER
        ) {
            return true
        }
        return event.isPrintingKey && !event.isCtrlPressed && !event.isMetaPressed
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (blocksKeyWhileReadOnly(keyCode, event)) return true
        return super.onKeyDown(keyCode, event)
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection? {
        if (composerReadOnly) {
            outAttrs.inputType = inputType
            outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
            return null
        }
        val base = super.onCreateInputConnection(outAttrs) ?: return null
        outAttrs.inputType = inputType
        outAttrs.imeOptions = EditorInfo.IME_ACTION_NONE or EditorInfo.IME_FLAG_NO_FULLSCREEN
        if (allowedContentMimeTypes.isNotEmpty()) {
            outAttrs.contentMimeTypes = allowedContentMimeTypes.toTypedArray()
        } else {
            outAttrs.contentMimeTypes = null
        }
        return object : InputConnectionWrapper(base, true) {
            override fun commitContent(info: InputContentInfo, flags: Int, opts: android.os.Bundle?): Boolean {
                if (composerReadOnly) return false
                return onCommitContentInternal?.invoke(info, flags) ?: false
            }

            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (composerReadOnly) return true
                return super.commitText(text, newCursorPosition)
            }

            override fun setComposingText(text: CharSequence?, newCursorPosition: Int): Boolean {
                if (composerReadOnly) return true
                return super.setComposingText(text, newCursorPosition)
            }

            override fun deleteSurroundingText(leftLength: Int, rightLength: Int): Boolean {
                if (composerReadOnly) return true
                return super.deleteSurroundingText(leftLength, rightLength)
            }
        }
    }

    override fun onTextContextMenuItem(id: Int): Boolean {
        if (composerReadOnly && (id == android.R.id.paste || id == android.R.id.pasteAsPlainText ||
                id == android.R.id.cut || id == android.R.id.replaceText)
        ) {
            // Keep copy/select working in read-only mode, never mutate the draft.
            return true
        }
        return super.onTextContextMenuItem(id)
    }
}

/**
 * Native Android multiline editor for [io.github.kouzakiumi.dsh_pocket] chat composer.
 *
 * Dart's TextEditingController remains the draft truth. Native emits full
 * `edit` snapshots (`text`, selection, composing, monotonic `inputSeq` and
 * `viewEpoch`); Dart acks with `ackInputSeq` and advances `externalRevision` only
 * for non-echo edits. Pure echo renders never call `setText`/`setSelection` or
 * touch composing spans.
 */
class NativeComposerEditor(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : FrameLayout(context) {
    companion object {
        const val VIEW_TYPE = "dsh/native/composer_editor"
        const val MAX_CONTENT_BYTES = 32 * 1024 * 1024
        const val MAX_CARET_COMPOSING_LENGTH = 1_000_000
    }

    internal val editText: ComposerEditText
    private var disposed = false
    private var rendered = false
    private var activeViewEpoch = 0
    private var activeRevision = -1
    private var lastExternalRevision = -1
    private var localInputSeq = 0
    private var lastFocusRequest = 0
    private var lastReportedFocus = false
    private var suppressCallbacks = false
    private var isEnsuringWatcher = false
    private var contentMimeTypes: List<String> = emptyList()
    private var lastCursorDrawableColor: Int? = null
    // BaseInputConnection.getComposingSpanStart/End only recognize its internal
    // COMPOSING span token. Obtain that token via the public setComposingSpans API
    // so externally applied composing regions are visible to the IME and to
    // currentSnapshot(), instead of setting an invisible marker with the flag alone.
    private val composingSpanToken: Any = run {
        val probe = SpannableString(" ")
        BaseInputConnection.setComposingSpans(probe)
        probe.getSpans(0, probe.length, Any::class.java).first { span ->
            (probe.getSpanFlags(span) and Spanned.SPAN_COMPOSING) != 0
        }
    }

    private data class Snapshot(
        val text: String,
        val selBase: Int,
        val selExt: Int,
        val compStart: Int,
        val compEnd: Int,
    )

    private var lastEmitted: Snapshot? = null
    private var lastVisual: VisualConfig? = null

    private data class VisualConfig(
        val font: Typeface,
        val fontSize: Float,
        val lineHeight: Float,
        val verticalPadding: Float,
        val textColor: Int,
        val hintColor: Int,
        val cursorColor: Int,
        val hint: String,
        val readOnly: Boolean,
        val contentMimeTypes: List<String>,
        val expands: Boolean,
        val maxLines: Int,
    )

    private val spanWatcher = object : SpanWatcher {
        override fun onSpanAdded(text: Spannable, what: Any, start: Int, end: Int) {
            if (what === this || isEnsuringWatcher || suppressCallbacks || disposed) return
            emitIfChanged()
        }

        override fun onSpanRemoved(text: Spannable, what: Any, start: Int, end: Int) {
            if (what === this || isEnsuringWatcher || suppressCallbacks || disposed) return
            emitIfChanged()
        }

        override fun onSpanChanged(text: Spannable, what: Any, ostart: Int, oend: Int, nstart: Int, nend: Int) {
            if (what === this || isEnsuringWatcher || suppressCallbacks || disposed) return
            emitIfChanged()
        }
    }

    private val textWatcher = object : TextWatcher {
        override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
        override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
        override fun afterTextChanged(s: Editable?) {
            if (disposed) return
            ensureSpanWatcher(s)
            emitIfChanged()
        }
    }

    init {
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        editText = ComposerEditText(context)
        addView(editText, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        editText.setOnFocusChangeListener { _, hasFocus ->
            if (disposed || suppressCallbacks) {
                lastReportedFocus = editText.hasFocus()
                return@setOnFocusChangeListener
            }
            if (lastReportedFocus != hasFocus) {
                lastReportedFocus = hasFocus
                action("focus", mapOf("viewEpoch" to activeViewEpoch, "focused" to hasFocus))
            }
        }
        editText.addTextChangedListener(textWatcher)
        editText.onEditingEvent = { emitIfChanged() }
        editText.onCommitContentInternal = { info, flags -> commitContent(info, flags) }
        ensureSpanWatcher(editText.text)
        lastReportedFocus = editText.hasFocus()
        lastEmitted = currentSnapshot()
    }

    private fun dp(value: Float): Int = (value * resources.displayMetrics.density).roundToInt()

    private fun ensureSpanWatcher(editable: Editable?) {
        if (editable == null || isEnsuringWatcher || disposed) return
        val start = editable.getSpanStart(spanWatcher)
        val end = editable.getSpanEnd(spanWatcher)
        if (start == 0 && end == editable.length && start <= end) return
        isEnsuringWatcher = true
        try {
            editable.setSpan(spanWatcher, 0, editable.length, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        } finally {
            isEnsuringWatcher = false
        }
    }

    private fun currentSnapshot(): Snapshot {
        val editable = editText.text
        val text = editable?.toString() ?: ""
        val len = text.length
        val rawSelStart = editText.selectionStart
        val rawSelEnd = editText.selectionEnd
        val selBase = if (rawSelStart in 0..len) rawSelStart else len
        val selExt = if (rawSelEnd in 0..len) rawSelEnd else len
        val rawCompStart = if (editable != null) BaseInputConnection.getComposingSpanStart(editable) else -1
        val rawCompEnd = if (editable != null) BaseInputConnection.getComposingSpanEnd(editable) else -1
        val hasComp = rawCompStart >= 0 && rawCompEnd > rawCompStart && rawCompEnd <= len
        return Snapshot(
            text = text,
            selBase = selBase,
            selExt = selExt,
            compStart = if (hasComp) rawCompStart else -1,
            compEnd = if (hasComp) rawCompEnd else -1,
        )
    }

    private fun emitIfChanged() {
        if (disposed || !rendered || suppressCallbacks || editText.inBatchEdit) return
        val next = currentSnapshot()
        if (next.text.length > MAX_CARET_COMPOSING_LENGTH) return
        if (next == lastEmitted) return
        lastEmitted = next
        localInputSeq++
        action(
            "edit",
            mapOf(
                "viewEpoch" to activeViewEpoch,
                "inputSeq" to localInputSeq,
                "text" to next.text,
                "selectionBase" to next.selBase,
                "selectionExtent" to next.selExt,
                "composingStart" to next.compStart,
                "composingEnd" to next.compEnd,
            ),
        )
    }

    private fun applyValueSilently(next: NativeComposerEditorModel) {
        suppressCallbacks = true
        try {
            editText.beginBatchEdit()
            try {
                val textChanged = editText.text.toString() != next.text
                val editable: Editable? = if (textChanged) {
                    val current = editText.text
                    if (current != null) {
                        current.replace(0, current.length, next.text)
                    } else {
                        editText.setText(next.text)
                    }
                    editText.text
                } else {
                    editText.text
                }
                if (editable != null) {
                    val (base, extent) = next.normalizedSelection()
                    val curStart = editText.selectionStart
                    val curEnd = editText.selectionEnd
                    if (textChanged || curStart != base || curEnd != extent) {
                        Selection.setSelection(editable, base, extent)
                    }
                    val (compStart, compEnd) = next.normalizedComposing()
                    val curCompStart = BaseInputConnection.getComposingSpanStart(editable)
                    val curCompEnd = BaseInputConnection.getComposingSpanEnd(editable)
                    if (textChanged || curCompStart != compStart || curCompEnd != compEnd) {
                        BaseInputConnection.removeComposingSpans(editable)
                        if (compStart >= 0 && compEnd > compStart) {
                            editable.setSpan(
                                composingSpanToken,
                                compStart,
                                compEnd,
                                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE or Spanned.SPAN_COMPOSING,
                            )
                        }
                    }
                    ensureSpanWatcher(editable)
                }
            } finally {
                editText.endBatchEdit()
            }
            lastEmitted = currentSnapshot()
            // Dynamic text/selection changes must refresh TextView's selection
            // hit region before the next long press (Android 11+ stale-width bug).
            editText.requestLayout()
            if (editText.hasFocus()) {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.restartInput(editText)
            }
        } finally {
            suppressCallbacks = false
            lastEmitted = currentSnapshot()
            lastReportedFocus = editText.hasFocus()
        }
    }

    fun render(data: Map<*, *>, font: Typeface = Typeface.DEFAULT) {
        if (disposed) return
        val next = NativeComposerEditorModel.parse(data)
            ?: throw IllegalArgumentException("Invalid native composer editor model")
        if (rendered && next.viewEpoch < activeViewEpoch) return
        if (rendered && next.viewEpoch == activeViewEpoch && next.revision < activeRevision) return

        val isNewEpoch = !rendered || next.viewEpoch > activeViewEpoch
        rendered = true
        activeViewEpoch = next.viewEpoch
        activeRevision = next.revision

        if (isNewEpoch || next.externalRevision > lastExternalRevision) {
            lastExternalRevision = next.externalRevision
            applyValueSilently(next)
        }

        val visual = VisualConfig(
            font = font,
            fontSize = next.fontSize,
            lineHeight = next.lineHeight,
            verticalPadding = next.verticalPadding,
            textColor = next.textColor,
            hintColor = next.hintColor,
            cursorColor = next.cursorColor,
            hint = next.hint,
            readOnly = next.readOnly,
            contentMimeTypes = next.contentMimeTypes,
            expands = next.expands,
            maxLines = next.maxLines,
        )
        if (visual != lastVisual) {
            applyVisual(visual)
            lastVisual = visual
        }

        // Focus synchronization (idempotent, never echoes redundant focus actions).
        if (!next.focused && editText.hasFocus()) {
            suppressCallbacks = true
            try {
                editText.clearFocus()
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                imm?.hideSoftInputFromWindow(editText.windowToken, 0)
            } finally {
                suppressCallbacks = false
                lastReportedFocus = editText.hasFocus()
            }
        }
        if (next.focusRequest > lastFocusRequest) {
            if (!next.readOnly) {
                suppressCallbacks = true
                try {
                    if (!editText.hasFocus()) editText.requestFocus()
                    if (editText.hasFocus()) {
                        lastFocusRequest = next.focusRequest
                        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                        imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
                    }
                } finally {
                    suppressCallbacks = false
                    lastReportedFocus = editText.hasFocus()
                }
            } else {
                lastFocusRequest = next.focusRequest
            }
        }
    }

    private fun applyVisual(config: VisualConfig) {
        editText.typeface = config.font
        val density = resources.displayMetrics.density
        val targetTextPx = config.fontSize * density
        if (abs(editText.textSize - targetTextPx) > 0.05f) {
            editText.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetTextPx)
        }
        val fm = editText.paint.fontMetricsInt
        val naturalLine = (fm.descent - fm.ascent).toFloat()
        val extraSpacing = (targetTextPx * config.lineHeight - naturalLine).coerceAtLeast(0f)
        editText.setLineSpacing(extraSpacing, 1.0f)
        if (editText.textColors.defaultColor != config.textColor ||
            editText.hintTextColors.defaultColor != config.hintColor
        ) {
            editText.setTextColor(config.textColor)
            editText.setHintTextColor(config.hintColor)
        }
        editText.hint = config.hint.ifEmpty { null }
        editText.ellipsize = null

        if (Build.VERSION.SDK_INT >= 29 && lastCursorDrawableColor != config.cursorColor) {
            lastCursorDrawableColor = config.cursorColor
            val cursorWidth = dp(2f).coerceAtLeast(2)
            editText.textCursorDrawable = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                setColor(config.cursorColor)
                setSize(cursorWidth, (targetTextPx * 1.1f).roundToInt().coerceAtLeast(cursorWidth))
            }
        }

        val wasReadOnly = editText.composerReadOnly
        editText.composerReadOnly = config.readOnly
        editText.allowedContentMimeTypes = config.contentMimeTypes
        contentMimeTypes = config.contentMimeTypes
        editText.isCursorVisible = !config.readOnly
        editText.showSoftInputOnFocus = !config.readOnly
        if (wasReadOnly && !config.readOnly && editText.hasFocus()) {
            // The read-only InputConnection was removed while the view stayed
            // focused. Recreate it without touching draft or composing state.
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.restartInput(editText)
            imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        }
        if (config.expands) {
            if (editText.maxLines != Int.MAX_VALUE) editText.maxLines = Int.MAX_VALUE
        } else if (editText.maxLines != config.maxLines) {
            editText.maxLines = config.maxLines
        }
        val padPx = dp(config.verticalPadding)
        // Keep a non-zero horizontal hit region. Android 11+ can otherwise use
        // stale content width after dynamic text/hint changes and ignore long presses.
        val horizontalPadPx = dp(4f)
        editText.setPaddingRelative(horizontalPadPx, padPx, horizontalPadPx, padPx)
        editText.requestLayout()
    }

    /** Framework IME rich-content commit (`ContentInsertionConfiguration` equivalent). */
    internal fun commitContent(
        info: InputContentInfo,
        flags: Int,
        openStream: (Uri) -> InputStream? = { uri -> context.contentResolver.openInputStream(uri) },
        requestPermission: (InputContentInfo) -> Unit = { it.requestPermission() },
    ): Boolean {
        if (disposed || editText.composerReadOnly || contentMimeTypes.isEmpty()) return false
        val description = info.description
        var mimeType: String? = null
        for (i in 0 until description.mimeTypeCount) {
            val candidate = description.getMimeType(i)
            if (candidate in contentMimeTypes) {
                mimeType = candidate
                break
            }
        }
        val mime = mimeType ?: return false
        val uri = info.contentUri
        val needsGrant = (flags and InputConnection.INPUT_CONTENT_GRANT_READ_URI_PERMISSION) != 0
        try {
            if (needsGrant) {
                try {
                    requestPermission(info)
                } catch (_: Exception) {
                    return false
                }
            }
            val bytes = openStream(uri)?.use { stream -> readBounded(stream, MAX_CONTENT_BYTES) } ?: return false
            if (bytes.isEmpty()) return false
            action(
                "contentInserted",
                mapOf(
                    "viewEpoch" to activeViewEpoch,
                    "mimeType" to mime,
                    "uri" to uri.toString(),
                    "data" to bytes,
                ),
            )
            return true
        } catch (_: Exception) {
            return false
        } finally {
            try {
                info.releasePermission()
            } catch (_: Exception) {
                // Permission may never have been granted; nothing to release.
            }
        }
    }

    private fun readBounded(stream: InputStream, maxBytes: Int): ByteArray? {
        val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
        val buffer = ByteArray(16 * 1024)
        var total = 0
        while (true) {
            val remaining = maxBytes - total
            val read = stream.read(buffer, 0, minOf(buffer.size, remaining + 1))
            if (read < 0) break
            if (read == 0) {
                val single = stream.read()
                if (single < 0) break
                if (total >= maxBytes) return null
                out.write(single)
                total++
                continue
            }
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    fun dispose() {
        if (disposed) return
        disposed = true
        editText.removeTextChangedListener(textWatcher)
        try {
            editText.text?.removeSpan(spanWatcher)
        } catch (_: RuntimeException) {
            // Buffer may already be detached.
        }
        editText.setOnFocusChangeListener(null)
        editText.onEditingEvent = null
        editText.onCommitContentInternal = null
    }
}
