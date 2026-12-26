package io.github.kouzakiumi.dsh_pocket.nativeui

import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.plugin.common.MethodChannel
import io.github.kouzakiumi.dsh_pocket.credentials.CredentialImports
import java.io.File

class CredentialImportPlugin : FlutterPlugin {
    private var channel: MethodChannel? = null

    override fun onAttachedToEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        val home = File(binding.applicationContext.filesDir.canonicalFile, "runtime/rootfs/root/.dsh")
        val vault = CredentialImports(home)
        val messenger = binding.binaryMessenger
        channel = MethodChannel(messenger, "dsh/native/credential_import",
            io.flutter.plugin.common.StandardMethodCodec.INSTANCE, messenger.makeBackgroundTaskQueue()).also { methods ->
            methods.setMethodCallHandler { call, result ->
                try {
                    when (call.method) {
                        "names" -> result.success(vault.names())
                        "approve" -> result.success(vault.approve(
                            requireNotNull(call.argument<String>("ref")),
                            requireNotNull(call.argument<String>("name")),
                            requireNotNull(call.argument<Map<String, String>>("endpoints")),
                        ))
                        else -> result.notImplemented()
                    }
                } catch (_: Exception) {
                    result.error("credential_unavailable", "Credential selection unavailable", null)
                }
            }
        }
    }

    override fun onDetachedFromEngine(binding: FlutterPlugin.FlutterPluginBinding) {
        channel?.setMethodCallHandler(null)
        channel = null
    }
}
