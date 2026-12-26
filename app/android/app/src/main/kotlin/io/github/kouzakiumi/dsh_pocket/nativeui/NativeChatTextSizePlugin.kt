package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory
import java.io.File

class NativeChatTextSizePlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/chat_text_size"
        binding.platformViewRegistry.registerViewFactory(
            name,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?) =
                    ChatTextSizeView(context, binding, "$name/$viewId")
            },
        )
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

private class ChatTextSizeView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private val app = context.applicationContext
    private val panel = NativeChatTextSizePanel(context) { method, value -> channel.invokeMethod(method, value) }

    override fun prepare(data: Map<*, *>): () -> Unit {
        val family = data["previewFamily"] as String
        val face = if (family == "theme") themeFace(data) else typeface(family)
        val font = settingsTypeface(data)
        return { panel.render(data, face, font) }
    }

    // Mirror ThemeLibrary's installed directory and single-file font rules.
    // Do not accept a path from the channel.
    private fun themeFace(data: Map<*, *>): Typeface {
        val id = data["themeId"] as String
        val name = data["themeFont"] as String
        require(id.matches(Regex("user-[a-z0-9]+(-[a-z0-9]+)*")))
        require(name.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) && ".." !in name)
        require(name.substringAfterLast('.').lowercase() in setOf("ttf", "otf"))
        val file = File(app.filesDir.canonicalFile, "themes/$id/$name")
        require(file.canonicalFile == file && file.isFile && file.length() in 12L..16L * 1024 * 1024)
        return checkNotNull(Typeface.Builder(file).build())
    }

    override fun getView() = panel

    override fun dispose() {
        super.dispose()
        panel.dispose()
    }
}
