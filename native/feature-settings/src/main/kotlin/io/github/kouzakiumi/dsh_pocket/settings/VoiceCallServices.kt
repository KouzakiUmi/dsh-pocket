package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal class CallInput(val notice: String?, val recognize: suspend (ByteArray) -> String)
internal class CallOutput(val notice: String? = null, val service: VoiceService? = null, val unavailable: Boolean = false)

/** Resolve before opening the mic. A confirmed route is held for this call only. Never retry
 * recorded audio against another host, profile, or billing method after a failed request. */
internal class VoiceCallServices(private val session: VoiceSession, private val s: L10n) {
    private suspend fun cloud(
        input: Boolean, custom: Boolean, name: String = "", output: String? = null,
    ): Pair<VoiceService, String>? {
        val profiles = session.profiles
        val profile = when {
            !custom -> null
            input -> profiles.service(true)
            else -> profiles.output(output) ?: throw VoiceNotConfigured()
        }
        val managed = if (!custom && session.current()) session.account?.takeIf { it.available() } else null
        if (managed == null && !custom && profiles.deepSeekKey() == null) return null
        val service = VoiceService.resolve(profile, profiles, managed, name, session.current)
        val endpoint = when {
            profile != null -> profile.endpoint().toString()
            managed != null -> s.phoneEngineTitle + " · " + s.voiceModeDeepseek
            input -> "https://api.deepseek.com/v1/tools/asr"
            else -> "https://api.deepseek.com/v1/tools/tts"
        }
        val description = when {
            !input -> s.speechVoicePrivacy
            profile == null -> s.speechCloudNotice
            else -> s.voiceCloudFooter
        }
        val charge = when {
            profile != null -> profile.model
            managed == null -> s.hubSettingsApiKey
            input -> s.voiceModeDeepseekHint
            else -> s.speechVoiceDeepseekFooter
        }
        return service to listOf(if (input) s.voiceCloudSection else s.speechReadAloud,
            endpoint, charge, description).joinToString("\n")
    }

    private suspend fun engine(mode: String): CallInput? {
        val host = session.localCarrier ?: session.remoteCarrier?.takeIf {
            mode == "engine" && it.kind == "remote-relay" && voiceSelection.allows(it)
        }
            ?: return null
        val relay = host === session.remoteCarrier
        val catalog = host.voiceCatalog(relay)
        if (!catalog.usable) return null
        val provider = catalog.providers.single { it.id == catalog.selected }
        val notice = if (!relay) null else {
            val where = if (provider.cloud) s.voiceRemoteCloud else s.commonRemoteHost
            s.remotePathRelay + "\n" + s.voiceRemoteHint + "\n" + where + " · " + provider.name
        }
        return CallInput(notice) { audio ->
            check(session.current())
            if (audio.size > 44 + 32000 * catalog.seconds) throw CallUtteranceTooLong()
            host.transcribeVoice(catalog, audio) { session.current() && (!relay || voiceSelection.allows(host)) }
        }
    }

    suspend fun input(): CallInput? {
        val mode = withContext(Dispatchers.IO) {
            voiceSelection.resolve(session.prefs.string(INPUT_KEY), session.remoteCarrier)
        }
        for (candidate in callRecognizerOrder(mode)) {
            if (!session.current()) return null
            try {
                if (candidate == "engine") {
                    engine(mode)?.let { return it }
                } else {
                    val (service, notice) = cloud(input = true, custom = candidate == "cloud") ?: continue
                    return CallInput(notice, service::transcribe)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                // Availability checks only. No recording exists yet.
            }
        }
        return null
    }

    suspend fun output(): CallOutput {
        val raw = withContext(Dispatchers.IO) { session.prefs.string(OUTPUT_KEY) }
        val source = voiceSource(raw)
        if (source == "system") return CallOutput()
        if (source !in setOf("openai", "deepseek", "preset", "custom")) return CallOutput(unavailable = true)
        return try {
            val route = cloud(false, source != "deepseek", deepSeekVoice(raw), raw)
            if (route == null) CallOutput() else CallOutput(route.second, route.first)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            CallOutput(unavailable = source != "deepseek")
        }
    }
}

internal class CallUtteranceTooLong : Exception()
