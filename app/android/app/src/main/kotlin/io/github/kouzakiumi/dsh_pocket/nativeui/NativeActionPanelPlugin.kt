package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.view.View
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

private class ActionView(
    val view: View,
    val render: (Map<*, *>, Typeface, Typeface) -> Unit,
    val dispose: () -> Unit,
)

/** Menus and inline chat actions use the same icon font and view-local channel. */
class NativeActionPanelPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        binding.register("dsh/native/action_panel") { context, action, height ->
            val panel = NativeActionPanel(context, action, height)
            ActionView(panel, panel::render, panel::dispose)
        }
        binding.register("dsh/native/change_card") { context, action, height ->
            val card = NativeChangeCard(context, action, height)
            ActionView(card, card::render, card::dispose)
        }
        binding.register("dsh/native/reply_actions") { context, action, _ ->
            val bar = NativeReplyActions(context, action)
            ActionView(bar, { data, _, icons -> bar.render(data, icons) }, bar::dispose)
        }
    }

    private fun FlutterPlugin.FlutterPluginBinding.register(
        name: String,
        build: (Context, (String, Map<String, Any>) -> Unit, (Double) -> Unit) -> ActionView,
    ) {
        platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                object : NativeFontPanelView(context, this@register, "$name/$viewId") {
                    private val panel = build(
                        context,
                        { method, data -> channel.invokeMethod(method, data) },
                        { height -> channel.invokeMethod("height", height) },
                    )

                    override fun prepare(data: Map<*, *>): () -> Unit {
                        val font = settingsTypeface(data)
                        val icons = typeface("DshIcons")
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

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}
