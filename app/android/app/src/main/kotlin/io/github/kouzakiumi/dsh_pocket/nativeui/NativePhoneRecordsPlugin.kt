package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformViewFactory

/**
 * Zero-arg plugin registering the Android-native phone records view (`dsh/native/phone_records`).
 *
 * Each PlatformView owns a dedicated `dsh/native/phone_records/$viewId` queued channel
 * so theme fonts load off the UI thread and stale routes cannot overwrite newer views.
 */
class NativePhoneRecordsPlugin : FlutterPlugin {
    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val name = VIEW_TYPE
        binding.platformViewRegistry.registerViewFactory(
            name,
            object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
                override fun create(context: Context, viewId: Int, args: Any?) =
                    PhoneRecordsView(context, binding, "$name/$viewId")
            },
        )
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) = Unit

    companion object {
        const val VIEW_TYPE = "dsh/native/phone_records"
    }
}

private class PhoneRecordsView(
    context: Context,
    binding: FlutterPlugin.FlutterPluginBinding,
    channelName: String,
) : NativeFontPanelView(context, binding, channelName) {
    private val view = NativePhoneRecords(context) { method, value ->
        channel.invokeMethod(method, value)
    }

    override fun prepare(data: Map<*, *>): () -> Unit {
        val font = uiTypeface(data)
        return { view.render(data, font) }
    }

    override fun getView() = view

    override fun dispose() {
        super.dispose()
        view.dispose()
    }
}
