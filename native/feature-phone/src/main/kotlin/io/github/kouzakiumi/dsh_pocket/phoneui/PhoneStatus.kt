package io.github.kouzakiumi.dsh_pocket.phoneui

import kotlinx.serialization.Serializable

/** PhoneControl's status revision is process scoped. Physical task IDs never default to "current". */
@Serializable
data class PhoneStatus(
    val statusRevision: Long,
    val enabled: Boolean,
    val taskProtocol: Int,
    val tasks: List<PhoneTask>,
    val task: PhoneTask,
    val selectedTaskId: Long = 0L,
    val parkedBackgroundDisplays: List<ParkedDisplay> = emptyList(),
    val taskInterruption: Interruption = Interruption(),
    val a11y: Accessibility = Accessibility(),
    val a11yKeeper: RestoreStatus = RestoreStatus(),
    val notifications: Boolean = false,
    val confirmationNotifications: Boolean = false,
    val bridgeListening: Boolean = false,
    val overlay: Boolean = false,
    val device: PhoneDevice = PhoneDevice(),
    val background: BackgroundState = BackgroundState(),
) {
    init {
        require(statusRevision > 0 && taskProtocol == 1)
    }

    val busy: Boolean get() = task.busy || tasks.any { it.busy }

    /** Expose every waiting/running task, with the selected one first. */
    val visibleTasks: List<PhoneTask>
        get() = (tasks + task).filter { it.id > 0 && it.showStop }.distinctBy { it.id }
            .sortedByDescending { it.id == selectedTaskId }

    val recovery: List<PhoneTask>
        get() {
            // A successor stop must not hide an older resource that still needs cleanup.
            val parked = parkedBackgroundDisplays.filter { it.taskId > 0 && it.cleanupFailed }
                .associate { it.taskId to PhoneTask(it.taskId, cleanupFailed = true, settling = it.releasing) }
            val stopped = linkedMapOf<String?, PhoneTask>()
            for (item in tasks) {
                if (item.id <= 0 || item.id in parked || item.showStop) continue
                if (!item.stopped && !item.finishing && !item.draining && !item.cleanupFailed) continue
                if (item.sessionId == null && item.canResume) continue
                val previous = stopped[item.sessionId]
                if (previous == null || item.priority >= previous.priority) stopped[item.sessionId] = item
            }
            return stopped.values + parked.values
        }

    val previewTasks: List<PhoneTask>
        get() = if (!enabled || background.preview?.available != true) emptyList()
        else tasks.filter { it.id > 0 && it.active && it.backgroundSlot && !it.stopped && !it.retiring }
}

@Serializable
data class PhoneTask(
    val id: Long,
    val sessionId: String? = null,
    val active: Boolean = false,
    val paused: Boolean = false,
    val stopped: Boolean = false,
    val app: String? = null,
    val waived: Boolean = false,
    val waitingForScreen: String? = null,
    val waitingForApp: AppWait? = null,
    val waitingForMs: Long? = null,
    val pendingCalls: Int = 0,
    val retiring: Boolean = false,
    val settling: Boolean = false,
    val finishing: Boolean = false,
    val draining: Boolean = false,
    val cleanupFailed: Boolean = false,
    val backgroundSlot: Boolean = false,
) {
    val waiting get() = waitingForScreen in setOf("main", "background") || waitingForApp != null
    val busy get() = active || pendingCalls != 0 || draining || waiting
    val showStop get() = !stopped && !retiring && (active || waiting && !finishing && !draining)
    val canResume get() = stopped && !busy && !retiring && !settling && !finishing && !cleanupFailed
    val canClean get() = cleanupFailed && !draining && !settling && pendingCalls == 0
    internal val priority get() = when {
        cleanupFailed -> 3
        finishing || draining || retiring -> 2
        else -> 1
    }
}

@Serializable
data class AppWait(val kind: String, val packageName: String? = null)

@Serializable
data class ParkedDisplay(val taskId: Long, val cleanupFailed: Boolean, val releasing: Boolean)

@Serializable
data class Interruption(
    val version: Int = 1,
    val state: String = "ready",
    val count: Int = 0,
    val batchToken: String? = null,
    val error: String? = null,
    val last: LastAction? = null,
) {
    val visible get() = state != "ready" || count > 0
    val canAcknowledge get() = version == 1 && batchToken != null && TOKEN.matches(batchToken) &&
        (state == "ready" && count in 1..256 && error == null ||
            state == "corrupt" && count == 0 && (error == null || error == "writeFailed"))

    private companion object {
        val TOKEN = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
    }
}

@Serializable
data class LastAction(val tool: String = "", val detail: String = "", val at: Long = 0L)

@Serializable
data class Accessibility(val enabled: Boolean = false, val serviceConnected: Boolean = false) {
    val ready get() = enabled && serviceConnected
}

@Serializable
data class RestoreStatus(val granted: Boolean = false, val path: String = "setup", val command: String = "")

@Serializable
data class PhoneDevice(
    val manufacturer: String = "",
    val sdkInt: Int = 0,
    val sideloaded: Boolean? = null,
    val restricted: String? = null,
) {
    val showGuide get() = when (restricted) {
        "guarded", "acknowledged" -> true
        "clear" -> false
        else -> sdkInt >= 33 && sideloaded != false
    }
}

@Serializable
data class PhoneLog(val time: Long, val tool: String, val app: String?, val summary: String, val decision: String)

enum class PhoneChannel(val wire: String) {
    Off("off"), Shizuku("shizuku"), Adb("adb"), Sui("sui"), Root("root");

    companion object {
        fun parse(value: String?) = entries.firstOrNull { it.wire == value }
    }
}

@Serializable
data class BackgroundState(
    val androidOk: Boolean = false,
    val reason: String? = null,
    val privileged: Privilege? = null,
    val shizuku: SharedProvider = SharedProvider(),
    val adb: AdbState = AdbState(),
    val root: RootStatus = RootStatus(),
    val parallelism: Parallelism? = null,
    val viewport: Viewport? = null,
    val preview: PreviewStatus? = null,
) {
    val channels get() = privileged?.takeIf { it.v == 1 }?.supportedModes.orEmpty()
        .mapNotNull { PhoneChannel.parse(it) }.distinct()
    val current get() = PhoneChannel.parse(privileged?.mode)?.takeIf { it in channels } ?: PhoneChannel.Off
    val ready get() = current != PhoneChannel.Off && privileged?.ready == true
}

@Serializable
data class Privilege(
    val v: Int, val mode: String, val ready: Boolean, val supportedModes: List<String>,
    val recommendedMode: String = "off", val reason: String? = null, val grantPath: String = "setup", val rootSelected: Boolean = false,
    val keep: KeepState = KeepState(),
)

@Serializable
data class KeepState(
    val enabled: Boolean = false, val mode: String = "off",
    val phase: String = "disabled", val reasonCode: String? = null,
)

@Serializable
data class SharedProvider(
    val installed: Boolean = false, val running: Boolean = false, val granted: Boolean = false,
    val provider: String? = null, val appInstalled: Boolean? = null,
)

@Serializable
data class AdbState(
    val wirelessDebugging: Boolean? = null, val paired: Boolean = false, val connected: Boolean = false,
)

@Serializable
data class RootStatus(
    val checked: Boolean = false, val connected: Boolean = false, val starting: Boolean = false,
    val reasonCode: String? = null,
)

@Serializable
data class Parallelism(
    val v: Int, val configuredLimit: Int, val effectiveLimit: Int, val heldSlots: Int, val reason: String? = null,
) {
    val valid get() = v == 1 && configuredLimit in 1..3 && effectiveLimit in 0..configuredLimit &&
        heldSlots in 0..3 && (effectiveLimit > 0 && reason == null ||
        reason in setOf("off", "unsupported", "connectionRequired", "busy", "transportSerial"))
}

@Serializable
data class Viewport(val v: Int, val preset: String) {
    val valid get() = v == 1 && preset in setOf("portrait", "landscape")
}

@Serializable
data class PreviewStatus(val v: Int, val enabled: Boolean) {
    val available get() = v == 1 && enabled
}

@Serializable
data class AndroidShell(
    val v: Int, val enabled: Boolean, val backend: String, val ready: Boolean,
    val shizuku: SharedProvider, val adb: AdbState, val uid: Int? = null,
    val reasonCode: String? = null, val limits: ShellLimits? = null,
) {
    val supported get() = v == 1 && backend in setOf("shizuku", "adb")
}

@Serializable
data class ShellLimits(val maxTimeoutMs: Long, val maxOutputBytes: Long)
