package io.github.kouzakiumi.dsh_pocket.phoneui

import android.app.Activity
import io.github.kouzakiumi.dsh_pocket.core.protocol.DshCarrier
import java.io.Closeable
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.Serializable

enum class PhonePage(val link: String) {
    Home("phone"), Rules("phone-app-rules"), Confirmation("phone-confirm"), AlwaysAllow("phone-always-allow"),
    Restrictions("phone-unlocks"), Dnd("phone-dnd"), Shell("phone-android-shell"), Skills("phone-skills"),
    Advanced("phone-advanced"), History("phone-records"), Restore("phone-a11y-restore"),
    System("system-actions"), SelfCheck("phone-self-check"), Guide("phone-background-guide"),
    AccessibilityGuide("phone-accessibility-guide");

    companion object {
        fun from(link: String?) = entries.firstOrNull { it.link == link } ?: when (link) {
            "phone-auto-collapse", "phone-edge-glow", "phone-system-island", "phone-return" -> Advanced
            else -> Home
        }
    }
}

enum class AppRule { Deny, Confirm, Normal }

enum class Confirmation(val wire: String) {
    Ask("ask"), Task("task"), Always("always");

    companion object {
        fun parse(wire: String?) = entries.firstOrNull { it.wire == wire } ?: Ask
    }
}

enum class Restriction(val wire: String) { System("systemPages"), Secrets("secretFields"), OwnApp("ownApp") }

private val packagePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
fun validPackage(value: String) = packagePattern.matches(value)

@Serializable
data class RuleDefaults(
    val denyPackages: List<String> = emptyList(),
    val confirmEveryWritePackages: List<String> = emptyList(),
) {
    fun rule(pkg: String) = when (pkg) {
        in denyPackages -> AppRule.Deny
        in confirmEveryWritePackages -> AppRule.Confirm
        else -> AppRule.Normal
    }
}

@Serializable
data class Policies(
    val denyPackages: List<String>,
    val confirmEveryWritePackages: List<String>,
    val confirmMode: String,
    val alwaysAllowEnabled: Boolean,
    val alwaysAllowPackages: List<String>,
    val unlocks: Map<String, Boolean>,
    val labels: Map<String, String> = emptyMap(),
    val defaults: RuleDefaults = RuleDefaults(),
    val localOcrEnabled: Boolean? = null,
    val autoDismissEnabled: Boolean? = null,
) {
    val confirmation get() = Confirmation.parse(confirmMode)
    val lifted get() = Restriction.entries.filter { unlocks[it.wire] == true }
    fun label(pkg: String) = labels[pkg]?.takeIf { it.isNotBlank() } ?: pkg
    fun rule(pkg: String) = RuleDefaults(denyPackages, confirmEveryWritePackages).rule(pkg)
    fun packages(retained: Collection<String>) =
        (denyPackages + confirmEveryWritePackages + defaults.denyPackages + defaults.confirmEveryWritePackages + retained)
            .distinct().sortedBy { label(it).lowercase() }

    /** Only hand-entered names use the add dialog's stricter grammar. Keep shipped package IDs editable. */
    fun allows(change: PolicyEdit, busy: Boolean): Boolean = when (change) {
        is PolicyEdit.Rule -> (validPackage(change.pkg) || change.pkg in packages(emptyList())) &&
            change.next != rule(change.pkg)
        is PolicyEdit.Allow -> alwaysAllowEnabled && if (change.add) {
            validPackage(change.pkg) && change.pkg !in alwaysAllowPackages
        } else change.pkg in alwaysAllowPackages
        is PolicyEdit.Always -> change.enabled != alwaysAllowEnabled
        is PolicyEdit.Confirm -> change.mode != confirmation
        is PolicyEdit.Lift -> change.enabled != (change.item in lifted) && (!change.enabled || !busy)
        is PolicyEdit.Ocr -> localOcrEnabled != null && localOcrEnabled != change.enabled
        is PolicyEdit.Dismiss -> autoDismissEnabled != null && autoDismissEnabled != change.enabled
    }

    fun changedRule(edit: PolicyEdit.Rule): RuleDefaults {
        fun update(list: List<String>, value: AppRule) =
            if (edit.next == value) (list + edit.pkg).distinct() else list - edit.pkg
        return RuleDefaults(update(denyPackages, AppRule.Deny), update(confirmEveryWritePackages, AppRule.Confirm))
    }
}

sealed interface PolicyEdit {
    data class Rule(val pkg: String, val next: AppRule) : PolicyEdit
    data class Always(val enabled: Boolean) : PolicyEdit
    data class Allow(val pkg: String, val add: Boolean) : PolicyEdit
    data class Confirm(val mode: Confirmation) : PolicyEdit
    data class Lift(val item: Restriction, val enabled: Boolean) : PolicyEdit
    data class Ocr(val enabled: Boolean) : PolicyEdit
    data class Dismiss(val enabled: Boolean) : PolicyEdit
}

data class EngineState(val phase: String, val safeMode: Boolean) {
    val running get() = phase == "running" || phase == "starting"
}

data class PhoneOptions(
    val disclosureAccepted: Boolean,
    val backgroundGuideSeen: Boolean,
    val returnAfterDone: Boolean,
    val opacity: Float,
    val autoFold: Boolean,
    val edgeGlow: Boolean,
    val systemIsland: Boolean,
    val hasIsland: Boolean,
    val islandShows: Boolean,
    val operatorModel: String? = null,
    val operatorConfigured: Boolean = false,
)

data class PhoneSnapshot(
    val status: PhoneStatus, val engine: EngineState, val options: PhoneOptions, val policies: Policies,
)

sealed interface PhoneEvent {
    data class Status(val value: PhoneStatus) : PhoneEvent
    data class Engine(val value: EngineState) : PhoneEvent
    data object SkillsChanged : PhoneEvent
}

enum class Option { AutoFold, EdgeGlow, Island, Return, GuideSeen }
enum class Destination { Accessibility, AppDetails, Notifications, ProviderSite }
enum class TaskCommand { Stop, Resume, Pause, Continue, Cleanup }
enum class SetupTarget { Dnd, Shell }

sealed interface PhoneChange {
    data class Master(val enabled: Boolean, val consent: Boolean = false) : PhoneChange
    data class Policy(val before: Policies, val edit: PolicyEdit) : PhoneChange
    data class Flag(val option: Option, val enabled: Boolean) : PhoneChange
    data class Opacity(val value: Float) : PhoneChange
    data class Task(val id: Long, val command: TaskCommand) : PhoneChange
    data class Acknowledge(val batchToken: String) : PhoneChange
    data object RetryStorage : PhoneChange
    class SelectOperator(val choice: PhoneOperatorChoice) : PhoneChange
    data object ClearOperator : PhoneChange
    data object ScreenRead : PhoneChange

    data class Mode(val channel: PhoneChannel) : PhoneChange
    data class Keep(val channel: PhoneChannel, val enabled: Boolean) : PhoneChange
    data class Preview(val enabled: Boolean) : PhoneChange
    data class Capacity(val limit: Int) : PhoneChange
    data class Layout(val preset: String) : PhoneChange
    data class Restore(val expectedPath: String) : PhoneChange
    data object PrepareRoot : PhoneChange

    data class Shell(val before: AndroidShell, val enabled: Boolean, val backend: String) : PhoneChange
    data object StopShell : PhoneChange
    data class Authorize(val target: SetupTarget, val channel: PhoneChannel) : PhoneChange
    data class Pairing(val target: SetupTarget) : PhoneChange
    // Deliberately no generated toString for the short-lived pairing code.
    class Pair(val target: SetupTarget, val code: String, val port: Int?) : PhoneChange
    data class Connect(val target: SetupTarget, val channel: PhoneChannel, val port: Int? = null) : PhoneChange
}

val PhoneChange.urgent get() = when (this) {
    is PhoneChange.Task -> command == TaskCommand.Stop || command == TaskCommand.Pause
    is PhoneChange.Mode -> channel == PhoneChannel.Off
    is PhoneChange.Master -> !enabled
    is PhoneChange.Shell -> !enabled
    PhoneChange.ClearOperator, PhoneChange.StopShell -> true
    else -> false
}

fun validPairing(code: String, port: Int?) = code.length == 6 && code.all { it in '0'..'9' } &&
    (port == null || port in 1..65535)

data class PhoneResult(
    val ok: Boolean,
    val reason: String? = null,
    val errorCode: String? = null,
    val pending: Boolean = false,
    val screenText: String? = null,
)

class PreviewFrame(
    val taskId: Long, val generation: Long, val sequence: Long, val state: String,
    val width: Int = 0, val height: Int = 0, val bytes: ByteArray? = null,
) {
    fun validFor(id: Long) = id > 0L && taskId == id && generation >= 0 && sequence >= 0 &&
        when (state) {
            "frame" -> width in 1..800 && height in 1..800 && bytes != null && bytes.size in 1..128 * 1024
            "off", "waiting", "protected", "inUse", "unavailable" -> bytes == null
            else -> false
        }
}

/** Android services stay in :pocket. Only UI-initiated settings and task lifecycle actions cross here. */
interface PhoneSettingsHost {
    val skills: PhoneSkillsHost
    val checks: PhoneChecksHost
    /** Shell binds only the current verified main chat on this device. */
    fun bindOperator(carrier: DshCarrier, sessionId: String, current: () -> Boolean): Closeable? = null
    suspend fun operatorChoices(): List<PhoneOperatorChoice> = emptyList()
    suspend fun attach(activity: Activity)
    fun events(): Flow<PhoneEvent>
    /** Read-only hint for the composer. Never applies pending onboarding settings. */
    suspend fun enabledConfirmation(): Confirmation? = null
    suspend fun read(): PhoneSnapshot
    suspend fun history(): List<PhoneLog>
    suspend fun shell(): AndroidShell
    suspend fun apply(change: PhoneChange): PhoneResult
    fun open(activity: Activity, destination: Destination): Boolean
    fun preview(taskId: Long): Flow<PreviewFrame>
    fun retire()
}
