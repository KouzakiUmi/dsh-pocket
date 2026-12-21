package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

class NativeSettingsSearchPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/settings_search"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                SettingsSearchView(context, binding, "$name/$viewId")
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

private class SettingsSearchView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private var epoch = 0
    private var index: NativeSettingsSearchIndex? = null
    private val page = NativeSettingsSearchPage(context, ::dispatch)

    private fun dispatch(method: String, args: Map<String, Any>) {
        val catalog = index ?: return
        if (args["viewEpoch"] != epoch) return
        val query = args["query"] as? String ?: return
        when (method) {
            "back" -> Unit
            "open" -> if (catalog.search(query).none { it.enabled && it.id == args["id"] }) return
            "ask" -> if (query.isBlank() || catalog.search(query).isNotEmpty()) return
            else -> return
        }
        channel.invokeMethod(method, args)
    }

    // Decode and index on the channel's serial background queue. No Flutter
    // frames or channel round trips are involved in typing or clearing text.
    override fun prepare(data: Map<*, *>): () -> Unit {
        val font = settingsTypeface(data)
        val next = NativeSettingsSearchIndex(data["entries"] as List<*>)
        val revision = data["viewEpoch"] as Int
        return {
            if (revision > epoch) {
                page.render(data, next, font)
                epoch = revision
                index = next
            }
        }
    }

    override fun getView() = page

    override fun dispose() {
        super.dispose()
        index = null
        page.dispose()
    }
}
