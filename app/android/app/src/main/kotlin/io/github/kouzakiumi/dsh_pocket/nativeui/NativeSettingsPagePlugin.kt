package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

class NativeSettingsPagePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/settings_page"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                SettingsPageView(context, binding, "$name/$viewId")
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

/** One Android view owns scrolling, focus, editing and all nested settings panels. */
private class SettingsPageView(
    private val context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private val panels = mutableMapOf<String, SettingsListBinding>()
    private val page = NativeSettingsPage(
        context,
        onBack = { epoch -> channel.invokeMethod("back", mapOf("viewEpoch" to epoch)) },
        onRow = { epoch, id, value ->
            channel.invokeMethod("row", mapOf("viewEpoch" to epoch, "id" to id, "value" to value))
        },
    )

    override fun prepare(data: Map<*, *>): () -> Unit {
        val models = mutableMapOf<String, Map<*, *>>()
        for (group in data["groups"] as List<*>) {
            val section = group as Map<*, *>
            val panel = section["panel"] as? Map<*, *> ?: continue
            val id = section["id"] as String
            require(models.put(id, panel) == null)
        }
        val icons = if ("slim_mode" in models) typeface("DshIcons") else Typeface.DEFAULT
        return {
            for (id in panels.keys - models.keys) panels.remove(id)?.dispose?.invoke()
            for ((id, model) in models) {
                panels.getOrPut(id) { createPanel(id, icons) }.render(model)
            }
            page.render(data, panels.mapValues { it.value.view })
        }
    }

    private fun createPanel(id: String, icons: Typeface): SettingsListBinding {
        val action: (String, Map<String, Any>) -> Unit = { method, args ->
            channel.invokeMethod(method, args + ("panel" to id))
        }
        // Native children measure at their natural height inside the page.
        return when (id) {
            "slim_mode" -> NativeSlimModePanel(context, action, {}).let {
                SettingsListBinding(it, { data -> it.render(data, icons) }, it::dispose)
            }
            "startup_mode" -> NativeStartupModePanel(context, action, {}).let {
                SettingsListBinding(it, it::render, it::dispose)
            }
            "ui_mode" -> NativeUiModePanel(context, action, {}).let {
                SettingsListBinding(it, it::render, it::dispose)
            }
            "table_tint" -> NativeTableTintPanel(context, action, {}).let {
                SettingsListBinding(it, it::render, it::dispose)
            }
            else -> error("Unknown interface panel: $id")
        }
    }

    override fun getView() = page

    override fun dispose() {
        super.dispose()
        page.dispose()
        panels.values.forEach { it.dispose() }
        panels.clear()
    }
}
