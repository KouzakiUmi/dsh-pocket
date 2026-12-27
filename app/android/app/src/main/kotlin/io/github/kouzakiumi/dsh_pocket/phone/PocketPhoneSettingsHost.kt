package io.github.kouzakiumi.dsh_pocket.phone

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import io.github.kouzakiumi.dsh_pocket.MainActivity
import io.github.kouzakiumi.dsh_pocket.core.platform.storage.FlutterSharedPrefsStore
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import io.github.kouzakiumi.dsh_pocket.notify.LiveActivity
import io.github.kouzakiumi.dsh_pocket.phone.a11y.OverlayPrefs
import io.github.kouzakiumi.dsh_pocket.phone.background.BackgroundPreview
import io.github.kouzakiumi.dsh_pocket.phone.background.PrivilegedActionGate
import io.github.kouzakiumi.dsh_pocket.phoneui.*
import io.github.kouzakiumi.dsh_pocket.runtime.RuntimeController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.Closeable
import kotlin.coroutines.resume

/** The only setting writer. Shares the app's controller, runtime, safety gate and preference stores. */
class PocketPhoneSettingsHost(context: Context) : PhoneSettingsHost {
    private val app = context.applicationContext
    private val prefs = FlutterSharedPrefsStore(app)
    private val controller get() = PhoneControl.get(app)
    private val runtime get() = RuntimeController.get(app)
    override val skills = PocketPhoneSkills(app)
    override val checks: PhoneChecksHost = PocketPhoneChecks(app)
    private val selection = PrivilegedActionGate()
    private val shellSelection = PrivilegedActionGate()
    private val operatorSelection = PrivilegedActionGate()
    @Volatile private var operator: PocketPhoneOperator? = null
    @Volatile private var revoked = false

    @Synchronized
    override fun bindOperator(carrier: DshCarrier, sessionId: String, current: () -> Boolean): Closeable? {
        if (carrier.kind != "http" || PhoneCaller.identifier(sessionId) == null || !current()) return null
        operator?.close()
        val binding = PocketPhoneOperator(app, carrier, sessionId, current,
            consent = { prefs.boolean(DISCLOSURE) == true },
            selected = { if (revoked) null else prefs.string(OPERATOR) })
        operator = binding
        return Closeable {
            synchronized(this@PocketPhoneSettingsHost) {
                if (operator === binding) operator = null
                binding.close()
            }
        }
    }

    override suspend fun operatorChoices() = operator?.choices().orEmpty()

    override suspend fun attach(activity: Activity) {
        val phone = withContext(Dispatchers.IO) { controller }
        withContext(Dispatchers.Main.immediate) {
            if (!activity.isDestroyed && !activity.isFinishing && AppVisibility.isResumed(activity)) {
                (activity as? MainActivity)?.attachPhonePrompts(phone)
            }
        }
    }

    // Capture only phase/mode. The runtime snapshot also contains connection credentials.
    private fun engine(value: Map<*, *>) = EngineState(
        phase = value["phase"] as? String ?: "error",
        safeMode = value["mode"] != "normal",
    )

    override fun events(): Flow<PhoneEvent> = callbackFlow<() -> PhoneEvent> {
        val owner = Any()
        val phone = controller
        val local = runtime
        val sink: (Map<String, Any?>) -> Unit = { event ->
            when (event["type"]) {
                "skillDraft", "skillOutcome" -> trySend { PhoneEvent.SkillsChanged }
                null -> trySend { PhoneEvent.Status(decodePhone(event)) }
            }
        }
        val engineSink = RuntimeController.EventSink { event ->
            if (event["type"] == "status") {
                val state = (event["status"] as? Map<*, *>)?.let(::engine)
                if (state != null) trySend { PhoneEvent.Engine(state) }
            }
        }
        phone.addSink(sink)
        phone.setSettingsObserving(owner, true)
        local.addSink(engineSink)
        awaitClose {
            local.removeSink(engineSink)
            phone.setSettingsObserving(owner, false)
            phone.removeSink(sink)
        }
    }.map { it() }.flowOn(Dispatchers.IO)

    override fun retire() {
        selection.select()
        shellSelection.select()
        checks.stop()
        PhoneControl.peek()?.cancelUnwantedBackgroundPendingIfInitialized()
    }

    private suspend fun status(): PhoneStatus {
        val snapshot = suspendCancellableCoroutine<Map<String, Any?>> { continuation ->
            controller.status { continuation.resumeWith(it) }
        }
        return decodePhone(snapshot)
    }

    override suspend fun enabledConfirmation(): Confirmation? = withContext(Dispatchers.IO) {
        if (!status().enabled) return@withContext null
        withContext(shortControl) { decodePhone<Policies>(controller.policiesMap()).confirmation }
    }

    override suspend fun read() = withContext(Dispatchers.IO) {
        val phone = controller
        val state = engine(runtime.status())
        val overlay = OverlayPrefs.read(app)
        val island = LiveActivity.islandSupport(app)
        val model = runCatching { prefs.string(OPERATOR) }.getOrNull()
        val selected = model?.let { runCatching { decodeOperator(it) }.getOrNull() }
        val options = PhoneOptions(
            disclosureAccepted = prefs.boolean(DISCLOSURE) == true,
            backgroundGuideSeen = prefs.boolean(GUIDE) == true,
            returnAfterDone = prefs.boolean(RETURN) ?: true,
            opacity = overlay.idleOpacity, autoFold = overlay.autoFold, edgeGlow = overlay.edgeGlow,
            systemIsland = overlay.systemIsland, hasIsland = island["vendor"] == true,
            islandShows = island["shows"] == true, operatorModel = selected, operatorConfigured = model != null,
        )
        val policies = withContext(shortControl) {
            // A choice the existing first-run flow already confirmed may still be awaiting delivery.
            val pending = prefs.string(CONFIRM_PENDING)
            if (pending != null && Confirmation.entries.any { it.wire == pending } &&
                phone.setPolicies(mapOf("confirmMode" to pending))) {
                prefs.remove(CONFIRM_PENDING)
            }
            decodePhone<Policies>(phone.policiesMap())
        }
        PhoneSnapshot(status(), state, options, policies)
    }

    private fun decodeOperator(text: String): String? {
        val obj = kotlinx.serialization.json.Json.parseToJsonElement(text) as? JsonObject ?: return null
        val model = (obj["model"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val provider = (obj["provider"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        return "$provider / $model"
    }

    override suspend fun history() = withContext(Dispatchers.IO) {
        decodePhone<List<PhoneLog>>(controller.log.toMaps(300)).sortedByDescending { it.time }
    }

    override suspend fun shell() = withContext(Dispatchers.IO) { decodePhone<AndroidShell>(controller.shell.status()) }

    override fun open(activity: Activity, destination: Destination): Boolean {
        val phone = PhoneControl.peek() ?: return false
        if (!AppVisibility.isResumed(activity)) return false
        val intent = when (destination) {
            Destination.Accessibility -> phone.accessibilitySettingsIntent()
            Destination.AppDetails -> phone.appDetailsIntent()
            Destination.Notifications -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE, app.packageName)
            Destination.ProviderSite -> Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/"))
        }
        return runCatching { activity.startActivity(intent) }.isSuccess
    }

    override fun preview(taskId: Long) = callbackFlow {
        val owner = Any()
        val phone = PhoneControl.peek()
        if (taskId <= 0 || phone == null || !AppVisibility.visible || !phone.isEnabled() || !phone.preview.enabled) {
            close()
            return@callbackFlow
        }
        phone.preview.addConsumer(owner, taskId, BackgroundPreview.ConsumerKind.APP_DIALOG) { event ->
            val frame = PreviewFrame(
                taskId = (event["taskId"] as? Number)?.toLong() ?: -1L,
                generation = (event["generation"] as? Number)?.toLong() ?: -1L,
                sequence = (event["sequence"] as? Number)?.toLong() ?: -1L,
                state = event["state"] as? String ?: "",
                width = event["width"] as? Int ?: 0, height = event["height"] as? Int ?: 0,
                bytes = event["imageBytes"] as? ByteArray,
            )
            if (frame.validFor(taskId)) trySend(frame)
        }
        awaitClose { phone.removePreviewConsumerIfInitialized(owner) }
    }.conflate().flowOn(Dispatchers.Main.immediate)

    override suspend fun apply(change: PhoneChange): PhoneResult {
        if (change == PhoneChange.ClearOperator) {
            synchronized(this) {
                operatorSelection.select()
                revoked = true
            }
            PhoneControl.peek()?.operatorBridge?.retire()
            return withContext(shortControl + NonCancellable) {
                PhoneResult(prefs.remove(OPERATOR) && !prefs.contains(OPERATOR))
            }
        }
        val phone = PhoneControl.peek() ?: return PhoneResult(false)
        val ticket = if (change is PhoneChange.Mode || change is PhoneChange.Master ||
            change == PhoneChange.PrepareRoot) selection.select() else selection.snapshot()
        val shellTicket = if (change == PhoneChange.StopShell || change is PhoneChange.Shell) {
            shellSelection.select()
        } else shellSelection.snapshot()
        val live = { selection.current(ticket) && shellSelection.current(shellTicket) }
        if (change is PhoneChange.Master && !change.enabled) return disable(phone)
        if (change is PhoneChange.Task) return withContext(Dispatchers.IO) {
            require(change.id > 0)
            PhoneResult(when (change.command) {
                TaskCommand.Stop -> phone.stopTask("USER", change.id)
                TaskCommand.Pause -> phone.pauseTask(change.id, true)
                TaskCommand.Continue -> phone.pauseTask(change.id, false)
                TaskCommand.Resume -> phone.resumeTask(change.id)
                TaskCommand.Cleanup -> phone.retryTaskCleanup(change.id)
            })
        }
        if (change == PhoneChange.StopShell) return withContext(Dispatchers.IO) {
            phone.shell.cancelAll()
            PhoneResult(true)
        }
        if (change is PhoneChange.Preview) return withContext(Dispatchers.Main.immediate) {
            PhoneResult(phone.isEnabled() && phone.preview.setEnabled(change.enabled))
        }
        if (change is PhoneChange.Mode) return changeMode(phone, change.channel, live)
        if (change is PhoneChange.ScreenRead) return withContext(Dispatchers.IO) {
            if (!phone.isEnabled() || !AppVisibility.visible) return@withContext PhoneResult(false)
            val response = phone.testScreen()
            PhoneResult(response["ok"] == true, reason = response["reason"] as? String,
                screenText = response["text"] as? String)
        }
        if (change is PhoneChange.Policy) return updatePolicy(phone, change)
        return when (change) {
            is PhoneChange.Master -> withContext(shortControl) {
                if (!live() || !AppVisibility.visible || engine(runtime.status()).safeMode) return@withContext PhoneResult(false)
                val accepted = prefs.boolean(DISCLOSURE) == true || change.consent && prefs.putBoolean(DISCLOSURE, true)
                PhoneResult(accepted && phone.background.preparePhoneEnable() && live() && phone.setEnabled(true))
            }
            is PhoneChange.Acknowledge -> withContext(Dispatchers.IO) {
                PhoneResult(phone.acknowledgeTaskInterruption(change.batchToken))
            }
            PhoneChange.RetryStorage -> withContext(Dispatchers.IO) { PhoneResult(phone.retryTaskInterruptionStorage()) }
            is PhoneChange.Flag -> withContext(shortControl) {
                PhoneResult(when (change.option) {
                    Option.Return -> prefs.putBoolean(RETURN, change.enabled)
                    Option.GuideSeen -> prefs.putBoolean(GUIDE, change.enabled)
                    Option.AutoFold -> OverlayPrefs.write(app, mapOf("autoCollapse" to change.enabled)).autoFold == change.enabled
                    Option.EdgeGlow -> OverlayPrefs.write(app, mapOf("edgeGlow" to change.enabled)).edgeGlow == change.enabled
                    Option.Island -> LiveActivity.islandSupport(app)["vendor"] == true &&
                        OverlayPrefs.write(app, mapOf("systemIsland" to change.enabled)).systemIsland == change.enabled
                })
            }
            is PhoneChange.Opacity -> withContext(shortControl) {
                require(change.value in OverlayPrefs.MIN_OPACITY..OverlayPrefs.MAX_OPACITY)
                OverlayPrefs.write(app, mapOf("idleOpacity" to change.value))
                PhoneResult(true)
            }
            is PhoneChange.SelectOperator -> {
                val slot = operatorSelection.select()
                val binding = operator ?: return PhoneResult(false)
                val before = withContext(shortControl) { prefs.string(OPERATOR) }
                // Catalog and key verification must never block an urgent revoke or task stop.
                if (!binding.validate(change.choice)) return PhoneResult(false)
                withContext(shortControl) {
                    if (!live() || operator !== binding || !operatorSelection.current(slot) ||
                        !binding.canChoose() || prefs.string(OPERATOR) != before) return@withContext PhoneResult(false)
                    val value = change.choice.preference()
                    revoked = true
                    phone.operatorBridge.retire()
                    val stored = prefs.putString(OPERATOR, value) && prefs.string(OPERATOR) == value
                    val saved = stored && binding.canChoose() && synchronized(this@PocketPhoneSettingsHost) {
                        if (live() && operator === binding && operatorSelection.current(slot)) {
                            revoked = false
                            true
                        } else false
                    }
                    if (!saved) prefs.remove(OPERATOR)
                    PhoneResult(saved)
                }
            }
            is PhoneChange.Shell -> withContext(shortControl) {
                val now = shell()
                if (!now.supported || now.enabled != change.before.enabled || now.backend != change.before.backend ||
                    change.enabled && (!phone.isEnabled() || !live() || !AppVisibility.visible)) PhoneResult(false)
                else phone.shell.configure(change.enabled, change.backend).result()
            }
            is PhoneChange.Keep -> withContext(shortControl) {
                if (!live() || !phone.isEnabled()) return@withContext PhoneResult(false)
                phone.stopSelfChecks()
                val (intent, failure) = phone.background.changeKeep(change.channel.wire, change.enabled)
                if (intent == null) phone.background.keepFailure(checkNotNull(failure)).result()
                else phone.background.saveKeep(intent).result()
            }
            is PhoneChange.Layout -> withContext(shortControl) {
                phone.background.setBackgroundViewport(change.preset).result()
            }
            is PhoneChange.Capacity -> withContext(shortControl) { phone.setBackgroundParallelLimit(change.limit).result() }
            else -> setup(phone, change, live)
        }
    }

    /** Old snapshots cannot expand a rule after another screen changed it. Unrelated fields never ride along. */
    private suspend fun updatePolicy(phone: PhoneControl, change: PhoneChange.Policy) = withContext(shortControl) {
        val before = change.before
        val edit = change.edit
        if (!AppVisibility.visible || !before.allows(edit, phone.hasActiveTask()) ||
            before != decodePhone<Policies>(phone.policiesMap())) return@withContext PhoneResult(false)
        val fields = when (edit) {
            is PolicyEdit.Confirm -> mapOf("confirmMode" to edit.mode.wire)
            is PolicyEdit.Lift -> mapOf("unlocks" to mapOf(edit.item.wire to edit.enabled))
            is PolicyEdit.Always -> mapOf("alwaysAllowEnabled" to edit.enabled)
            is PolicyEdit.Allow -> mapOf("alwaysAllowPackages" to if (edit.add) {
                before.alwaysAllowPackages + edit.pkg
            } else before.alwaysAllowPackages - edit.pkg)
            is PolicyEdit.Rule -> before.changedRule(edit).let {
                mapOf("denyPackages" to it.denyPackages, "confirmEveryWritePackages" to it.confirmEveryWritePackages)
            }
            is PolicyEdit.Ocr -> mapOf("localOcrEnabled" to edit.enabled)
            is PolicyEdit.Dismiss -> mapOf("autoDismissEnabled" to edit.enabled)
        }
        // PhoneControl.setPolicies re-checks all pending, running and draining tasks under its admission lock.
        val accepted = phone.setPolicies(fields)
        if (accepted && edit is PolicyEdit.Confirm) prefs.remove(CONFIRM_PENDING)
        PhoneResult(accepted)
    }

    /** Disable admission first. A slow channel handoff must not delay the master off request. */
    private suspend fun disable(phone: PhoneControl): PhoneResult = withContext(NonCancellable) {
        phone.stopSelfChecks()
        val cleared = phone.background.clearKeep()
        phone.background.cancelRootSelection()
        suspendCancellableCoroutine { pending ->
            dispatchPhoneDisable(shortControl.asExecutor(), transport.asExecutor(), {
                val off = phone.setEnabled(false)
                phone.background.saveKeep(cleared)
                off
            }, { phone.background.setBackgroundMode("off")["ok"] == true }) {
                pending.resumeWith(it.map { ok -> PhoneResult(ok) })
            }
        }
    }

    private suspend fun changeMode(phone: PhoneControl, channel: PhoneChannel, live: () -> Boolean): PhoneResult {
        phone.stopSelfChecks()
        val pending = phone.background.clearKeepForMode(channel.wire)
        if (channel != PhoneChannel.Root) phone.background.cancelRootSelection()
        return withContext(if (channel == PhoneChannel.Off) transport + NonCancellable else transport) {
            if (pending != null) phone.background.saveKeep(pending)
            if (!live() && channel != PhoneChannel.Off ||
                channel != PhoneChannel.Off && (!phone.isEnabled() || !AppVisibility.visible ||
                    channel !in status().background.channels)) return@withContext PhoneResult(false)
            phone.background.setBackgroundMode(channel.wire,
                if (channel == PhoneChannel.Off) ({ true }) else live).result()
        }
    }

    private suspend fun setup(phone: PhoneControl, change: PhoneChange, live: () -> Boolean) =
        withContext(transport) {
            if (!live() || !AppVisibility.visible) return@withContext PhoneResult(false)
            val bg = phone.background
            fun enabled() = live() && phone.isEnabled()
            when (change) {
                PhoneChange.PrepareRoot -> {
                    if (!enabled() || PhoneChannel.Root !in status().background.channels) return@withContext PhoneResult(false)
                    bg.cancelUnwantedPending()
                    bg.prepareRoot(live).result()
                }
                is PhoneChange.Restore -> {
                    val now = status()
                    val path = now.background.privileged?.grantPath ?: now.a11yKeeper.path
                    if (!enabled() || path != change.expectedPath) return@withContext PhoneResult(false)
                    if (path == "root" && bg.rootGrantSelected()) bg.grantRootSecureSettings().result()
                    else if (path != "root" && !bg.rootGrantSelected()) phone.grantSecureSettings(live).result()
                    else PhoneResult(false)
                }
                is PhoneChange.Authorize -> {
                    require(change.channel in setOf(PhoneChannel.Shizuku, PhoneChannel.Sui))
                    if (change.target == SetupTarget.Shell) {
                        PhoneResult(shell().backend == "shizuku" && live() && phone.shell.requestShizukuPermission())
                    } else {
                        val now = status().background
                        PhoneResult(change.channel in now.channels && enabled() &&
                            bg.requestShizukuPermission(change.channel.wire))
                    }
                }
                is PhoneChange.Pairing -> if (change.target == SetupTarget.Shell) {
                    if (shell().backend == "adb" && live()) phone.shell.startAdbPairing().result() else PhoneResult(false)
                } else if (enabled()) bg.adbStartPairing().result() else PhoneResult(false)
                is PhoneChange.Pair -> {
                    require(validPairing(change.code, change.port))
                    if (change.target == SetupTarget.Shell) {
                        if (shell().backend == "adb" && live()) phone.shell.pairAdb(change.code, change.port).result()
                        else PhoneResult(false)
                    } else if (enabled()) bg.adbPair(change.code, change.port).result() else PhoneResult(false)
                }
                is PhoneChange.Connect -> {
                    require(change.port == null || change.port in 1..65535)
                    if (change.target == SetupTarget.Shell) {
                        val current = shell()
                        if (current.enabled && current.backend == change.channel.wire && live()) {
                            phone.shell.connect(change.port).result()
                        } else PhoneResult(false)
                    } else if (enabled() && change.channel == PhoneChannel.Adb) bg.adbConnect(change.port, live).result()
                    else PhoneResult(false)
                }
                else -> error("Unexpected phone setting")
            }
        }

    private fun Map<String, Any?>.result() = PhoneResult(
        ok = this["ok"] == true, reason = this["reason"] as? String,
        errorCode = this["errorCode"] as? String, pending = this["pending"] == true,
    )

    private companion object {
        const val DISCLOSURE = "phone_disclosure_v1"
        const val RETURN = "phone_return_after_done"
        const val GUIDE = "phone_background_guide_seen_v1"
        const val CONFIRM_PENDING = "phone_confirm_pending"
        const val OPERATOR = "phone_operator_model"
        val shortControl = Dispatchers.IO.limitedParallelism(1)
        val transport = Dispatchers.IO.limitedParallelism(1)
    }
}
