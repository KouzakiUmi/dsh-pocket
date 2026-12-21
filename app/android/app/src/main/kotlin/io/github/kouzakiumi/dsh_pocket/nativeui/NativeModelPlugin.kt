package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory
import java.io.File

class NativeModelPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = "dsh/native/session_models"
        binding.platformViewRegistry.registerViewFactory(name, object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?) =
                ModelPickerView(context, binding, "$name/$viewId")
        })
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit
}

private class ModelPickerView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private val picker = NativeModelPicker(context) { revision, id ->
        channel.invokeMethod("pick", mapOf("revision" to revision, "id" to id))
    }.apply { alpha = 0f }

    private val themes = File(context.filesDir, "themes")
    private var lastFont: Pair<Triple<String, String, Long>, Typeface>? = null

    // Only the active pack's validated local filename is sent by Flutter.
    // Resolve it on the serial channel queue, never in ListView.getView.
    private fun modelFont(data: Map<*, *>): Typeface {
        val colors = data["colors"] as? Map<*, *> ?: return Typeface.DEFAULT
        val custom = colors["themeFont"] as? Map<*, *>
            ?: return typeface(colors["family"] as? String ?: "system")
        val id = custom["id"] as String
        val file = custom["file"] as String
        val revision = (custom["revision"] as Number).toLong()
        val key = Triple(id, file, revision)
        lastFont?.let { if (it.first == key) return it.second }
        require(id.matches(Regex("user-[a-z0-9]+(-[a-z0-9]+)*")))
        require(file.matches(Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,79}")) && ".." !in file)
        require(file.substringAfterLast('.').lowercase() in setOf("ttf", "otf"))
        val folder = File(themes.canonicalFile, id)
        val path = File(folder, file)
        require(path.canonicalFile == path)
        val face = checkNotNull(Typeface.Builder(path).build())
        lastFont = key to face
        return face
    }

    override fun prepare(data: Map<*, *>): () -> Unit {
        val face = modelFont(data)
        return {
            picker.render(data, face)
            picker.alpha = 1f
        }
    }

    override fun getView() = picker

    override fun dispose() {
        super.dispose()
        picker.dispose()
    }
}
