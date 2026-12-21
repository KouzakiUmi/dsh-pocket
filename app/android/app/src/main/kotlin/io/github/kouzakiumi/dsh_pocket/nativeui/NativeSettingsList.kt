package io.github.kouzakiumi.dsh_pocket.nativeui

import android.content.Context
import android.graphics.Typeface
import android.view.View
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.platform.PlatformView
import io.flutter.plugin.platform.PlatformViewFactory

internal class SettingsListBinding(
    val view: View,
    val render: (Map<*, *>, Typeface) -> Unit,
    val dispose: () -> Unit,
)

/** Use the same serial font loader for embedded and standalone settings. */
internal fun FlutterPlugin.FlutterPluginBinding.registerSettingsList(
    name: String,
    build: (Context, (String, Any?) -> Unit, (Double) -> Unit) -> SettingsListBinding,
) {
    platformViewRegistry.registerViewFactory(
        name,
        object : PlatformViewFactory(StandardMessageCodec.INSTANCE) {
            override fun create(context: Context, viewId: Int, args: Any?): PlatformView {
                return object : NativeFontPanelView(context, this@registerSettingsList, "$name/$viewId") {
                    private val panel = build(
                        context,
                        { method, value -> channel.invokeMethod(method, value) },
                        { heightDp -> channel.invokeMethod("height", heightDp) },
                    )

                    override fun prepare(data: Map<*, *>): () -> Unit {
                        val face = settingsTypeface(data)
                        return { panel.render(data, face) }
                    }

                    override fun getView() = panel.view

                    override fun dispose() {
                        super.dispose()
                        panel.dispose()
                    }
                }
            }
        },
    )
}
