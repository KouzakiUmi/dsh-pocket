package io.github.kouzakiumi.dsh_pocket

import android.content.Context
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.embedding.engine.FlutterEngineCache
import io.flutter.embedding.engine.dart.DartExecutor
import io.flutter.plugin.common.MethodChannel
import io.github.kouzakiumi.dsh_pocket.diagnostics.CrashEvidence
import io.github.kouzakiumi.dsh_pocket.files.FilesPlugin
import io.github.kouzakiumi.dsh_pocket.links.LinksPlugin
import io.github.kouzakiumi.dsh_pocket.notify.NotifyPlugin
import io.github.kouzakiumi.dsh_pocket.phone.PhonePlugin
import io.github.kouzakiumi.dsh_pocket.remote.RemoteBackgroundService
import io.github.kouzakiumi.dsh_pocket.runtime.PocketGithubPlugin
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimePlugin
import io.github.kouzakiumi.dsh_pocket.share.SharePlugin
import io.github.kouzakiumi.dsh_pocket.shortcuts.ShortcutsPlugin
import io.github.kouzakiumi.dsh_pocket.update.UpdatePlugin
import io.github.kouzakiumi.dsh_pocket.voice.VoicePlugin

/** Activity and the companion service own leases on this same process engine. */
object DshFlutterEngine {
    const val ENGINE_ID = "dsh-main"

    @Synchronized
    fun getOrCreate(context: Context): FlutterEngine {
        CrashEvidence.install(context)
        val cache = FlutterEngineCache.getInstance()
        cache.get(ENGINE_ID)?.let { return it }
        val appContext = context.applicationContext
        return FlutterEngine(appContext).also { engine ->
            val runtime = RuntimePlugin()
            engine.plugins.add(runtime)
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativePetVoicePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeOutputPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeDiffPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeReplyPrefsPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeLanguagePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeQuickPanelItemsPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeSlimModePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeTableTintPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeUiModePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeStartupModePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeSettingsPagePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeSettingsSearchPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeSessionSearchPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeActionPanelPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeFontPickerPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeChatTextSizePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativePhoneRecordsPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeHivePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeLogPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeChatPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeModelPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeComposerPalettePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeComposerEditorPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeDraftPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeSessionProbePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.NativeSessionPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.CredentialImportPlugin())
            engine.plugins.add(PocketGithubPlugin())
            engine.plugins.add(PhonePlugin())
            engine.plugins.add(NotifyPlugin())
            engine.plugins.add(FilesPlugin())
            engine.plugins.add(LinksPlugin())
            engine.plugins.add(UpdatePlugin())
            engine.plugins.add(VoicePlugin())
            engine.plugins.add(SharePlugin())
            engine.plugins.add(ShortcutsPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.diagnostics.DiagnosticsPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.media.MediaPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.media.MediaVideoPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.icons.LauncherIconPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.theme.DynamicColorPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.feel.FeelPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.performance.PerformancePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativeui.PerformanceViewPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.pet.PetOverlayPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.islands.IslandsPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativemedia.NativeMediaPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.nativefiles.NativeFilesPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.web.WebFilesPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.launch.LaunchPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.launch.LaunchClipPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.icons.PictureShortcutPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.usage.UsagePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionVoicePlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.speech.SpeechPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionWidgetPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionReminderPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionMapPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionEmbeddingPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionNoticesPlugin())
            engine.plugins.add(io.github.kouzakiumi.dsh_pocket.companion.CompanionAlwaysOnPlugin())
            // A disconnect can arrive after MainActivity has detached from this cached engine.
            MethodChannel(
                engine.dartExecutor.binaryMessenger, "io.github.kouzakiumi.dsh_pocket/remote_background",
            ).setMethodCallHandler { call, result ->
                when (call.method) {
                    "requestRemoteLocation" -> runtime.requestRemoteLocation(result)
                    "setRemoteActive", "setRemoteWorkActive", "setRemoteAudio", "setRemoteLocation" -> {
                        val enabled = call.arguments as? Boolean
                        if (enabled == null) {
                            result.error("bad_args", "Expected a boolean", null)
                        } else {
                            when (call.method) {
                                "setRemoteActive" -> RemoteBackgroundService.setRemoteActive(appContext, enabled)
                                "setRemoteWorkActive" -> RemoteBackgroundService.setRemoteWorkActive(enabled)
                                "setRemoteAudio" -> RemoteBackgroundService.setRemoteAudio(enabled)
                                "setRemoteLocation" -> RemoteBackgroundService.setRemoteLocation(enabled)
                            }
                            result.success(null)
                        }
                    }
                    else -> result.notImplemented()
                }
            }
            engine.dartExecutor.executeDartEntrypoint(DartExecutor.DartEntrypoint.createDefault())
            cache.put(ENGINE_ID, engine)
        }
    }

}
