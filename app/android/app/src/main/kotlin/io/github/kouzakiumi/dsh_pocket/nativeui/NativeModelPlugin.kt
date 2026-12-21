package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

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

    override fun prepare(data: Map<*, *>): () -> Unit {
        val face = uiTypeface(data["colors"] as? Map<*, *> ?: emptyMap<Any, Any>())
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
