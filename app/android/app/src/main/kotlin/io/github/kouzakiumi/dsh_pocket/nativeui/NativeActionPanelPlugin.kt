package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.view.View
import android.widget.LinearLayout
import kotlin.math.roundToInt
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

private class ActionView(
    val view: View,
    val render: (Map<*, *>, Typeface, Typeface) -> Unit,
    val dispose: () -> Unit,
)

/** Menus and inline chat actions use the same icon font and view-local channel. */
class NativeActionPanelPlugin : FlutterPlugin {
    private var snapshots: ProcessRowSnapshots? = null
    private lateinit var fonts: NativePanelFonts
    private lateinit var taskQueue: BinaryMessenger.TaskQueue

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        fonts = NativePanelFonts(binding.applicationContext, binding)
        taskQueue = binding.binaryMessenger.makeBackgroundTaskQueue()
        snapshots = ProcessRowSnapshots(binding, fonts, taskQueue)
        binding.register("dsh/native/chat_header") { context, action, _ ->
            val header = NativeChatHeader(context, action)
            ActionView(header, header::render, header::dispose)
        }
        binding.register("dsh/native/schedule_picker", needsIcons = false) { context, action, _ ->
            val picker = NativeSchedulePicker(context, action)
            ActionView(picker, { data, font, _ -> picker.render(data, font) }, picker::dispose)
        }
        binding.register("dsh/native/composer_key") { context, action, _ ->
            val key = NativeComposerKey(context, action)
            ActionView(key, { data, _, icons -> key.render(data, icons) }, key::dispose)
        }
        binding.register("dsh/native/composer_levels", needsIcons = false) { context, _, _ ->
            val levels = NativeComposerLevels(context)
            ActionView(levels, { data, _, _ -> levels.render(data) }, levels::dispose)
        }
        binding.register("dsh/native/plus_grid") { context, action, height ->
            val grid = NativePlusGrid(context, action, height)
            ActionView(grid, grid::render, grid::dispose)
        }
        binding.register("dsh/native/process_row") { context, action, height ->
            val row = NativeProcessRow(context, action, height)
            ActionView(row, row::render, row::dispose)
        }
        binding.register("dsh/native/action_panel") { context, action, height ->
            val panel = NativeActionPanel(context, action, height)
            ActionView(panel, panel::render, panel::dispose)
        }
        binding.register("dsh/native/session_list") { context, action, _ ->
            val list = NativeSessionList(context, action)
            ActionView(list, { data, font, icons -> list.render(data, font, icons) }, list::dispose)
        }
        binding.register("dsh/native/change_card") { context, action, height ->
            val card = NativeChangeCard(context, action, height)
            ActionView(card, card::render, card::dispose)
        }
        binding.register("dsh/native/turn_footnote") { context, action, _ ->
            val label = NativeTurnFootnote(context, action)
            ActionView(label, label::render, label::dispose)
        }
        binding.register("dsh/native/step_detail") { context, action, _ ->
            val page = NativeStepDetailPage(context, action)
            ActionView(page, page::render, page::dispose)
        }
        binding.register("dsh/native/message_math", needsIcons = false) { context, action, _ ->
            val math = NativeMessageMath(context, action)
            ActionView(math, { data, font, _ -> math.render(data, font) }, math::dispose)
        }
        val stripType = "dsh/native/composer_strip"
        binding.platformViewRegistry.registerViewFactory(stripType, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                object : NativeFontPanelView(context, binding, "$stripType/$viewId", fonts, taskQueue) {
                    private val strip = NativeComposerStrip(context) { method, data -> channel.invokeMethod(method, data) }
                    override fun prepare(data: Map<*, *>) = strip.prepare(data, settingsTypeface(data), typeface("DshIcons"))
                    override fun getView() = strip
                    override fun dispose() {
                        super.dispose()
                        strip.dispose()
                    }
                }
        })
        val imageType = "dsh/native/message_image"
        binding.platformViewRegistry.registerViewFactory(imageType, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                object : NativeQueuedPanelView(binding, "$imageType/$viewId", fonts, taskQueue) {
                    private val image = NativeMessageImage(
                        context,
                        { method, data -> channel.invokeMethod(method, data) },
                        { height -> channel.invokeMethod("height", height) },
                    )

                    override fun prepare(data: Map<*, *>) = image.prepare(data)

                    override fun getView() = image

                    override fun dispose() {
                        super.dispose()
                        image.dispose()
                    }
                }
        })
        val tableGroups = NativeMessageTable.ScrollGroups()
        binding.register("dsh/native/message_table", needsIcons = false) { context, action, height ->
            val table = NativeMessageTable(context, action, height)
            ActionView(table, { data, font, _ -> table.render(data, font, tableGroups) }, table::dispose)
        }
        binding.register("dsh/native/message_alert") { context, action, height ->
            val alert = NativeMessageAlert(context, action, height)
            ActionView(alert, alert::render, alert::dispose)
        }
        binding.register("dsh/native/message_code") { context, action, height ->
            val code = NativeMessageCode(context, action, height)
            ActionView(code, code::render, code::dispose)
        }
        binding.register("dsh/native/message_body", needsIcons = false) { context, action, height ->
            val body = NativeMessageBody(context, action, height)
            ActionView(body, { data, font, _ -> body.render(data, font) }, body::dispose)
        }
        binding.register("dsh/native/message_selection") { context, action, _ ->
            val panel = NativeMessageSelection(context, action)
            ActionView(panel, panel::render, panel::dispose)
        }
        binding.register("dsh/native/trajectory") { context, action, height ->
            val panel = NativeTrajectoryPanel(context, action, height)
            ActionView(panel, panel::render, panel::dispose)
        }
        binding.register("dsh/native/reply_actions") { context, action, _ ->
            val row = ReplyControls(context, action)
            ActionView(row, row::render, row::dispose)
        }
    }

    private fun FlutterPlugin.FlutterPluginBinding.register(
        name: String,
        needsIcons: Boolean = true,
        build: (Context, (String, Map<String, Any>) -> Unit, (Double) -> Unit) -> ActionView,
    ) {
        platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                object : NativeFontPanelView(context, this@register, "$name/$viewId", fonts, taskQueue) {
                    private val panel = build(
                        context,
                        { method, data -> channel.invokeMethod(method, data) },
                        { height -> channel.invokeMethod("height", height) },
                    )

                    override fun prepare(data: Map<*, *>): () -> Unit {
                        val font = settingsTypeface(data)
                        val icons = if (needsIcons) typeface("DshIcons") else Typeface.DEFAULT
                        (panel.view as? NativeProcessRow)?.let { row ->
                            val mono = (data["monoFont"] as? Map<*, *>)?.let(::uiTypeface) ?: Typeface.MONOSPACE
                            return { row.render(data, font, icons, mono) }
                        }
                        return { panel.render(data, font, icons) }
                    }

                    override fun getView() = panel.view

                    override fun dispose() {
                        super.dispose()
                        panel.dispose()
                    }
                }
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        snapshots?.dispose()
        snapshots = null
    }
}

/** Keep a reply and its footnote in one platform view when they share a line. */
private class ReplyControls(
    context: Context,
    private val action: (String, Map<String, Any>) -> Unit,
) : LinearLayout(context) {
    private val bar = NativeReplyActions(context, action)
    private var label: NativeTurnFootnote? = null

    init {
        orientation = HORIZONTAL
        isBaselineAligned = false
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    fun render(data: Map<*, *>, font: Typeface, icons: Typeface) {
        bar.render(data, icons)
        val note = data["footnote"] as? Map<*, *>
        if (note == null) {
            label?.let {
                it.dispose()
                removeView(it)
                label = null
                bar.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            }
            return
        }
        val width = ((data["rows"] as List<*>).size * 36f * resources.displayMetrics.density).roundToInt()
        if (bar.layoutParams.width != width) bar.layoutParams = LayoutParams(width, LayoutParams.MATCH_PARENT)
        val footnote = label ?: NativeTurnFootnote(context, action).also {
            label = it
            addView(it, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        }
        footnote.render(note, font, icons)
    }

    fun dispose() {
        label?.dispose()
        bar.dispose()
    }
}
