package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import java.time.Instant
import java.time.ZoneId
import kotlinx.serialization.json.*

private const val DEVICE_LIST = "deviceHub/list"
private const val DEVICE_LOGOUT = "deviceHub/requestLogout"

internal class SignedDevice(
    val id: String,
    val kind: String,
    val secure: Boolean,
    val live: Boolean,
    val model: String?,
    val browser: String?,
    val platform: String?,
    val login: Long?,
) {
    fun label(s: L10n) = (model ?: browser ?: when (kind) {
        "phone" -> s.devicesKindPhone
        "desktop" -> s.devicesKindDesktop
        "browser" -> s.devicesKindBrowser
        else -> s.devicesKindOther
    }).ifBlank { s.devicesKindOther }

    fun details(s: L10n, current: Boolean, signingOut: Boolean, now: Long = System.currentTimeMillis()) =
        buildList {
            if (signingOut) add(s.devicesSignOutInProgress)
            if (!secure) add(s.devicesInsecure)
            when {
                current -> add(s.devicesThisDevice)
                live -> add(s.devicesOnline)
                login != null -> add(s.devicesLastSignIn(lastSeen(s, login, now)))
            }
            platform?.let { add(it) }
            if (model != null && browser != null) add(browser)
        }.joinToString(" · ")
}

internal fun lastSeen(s: L10n, login: Long, now: Long): String {
    val instant = Instant.ofEpochMilli(login)
    val today = Instant.ofEpochMilli(now)
    val minutes = java.time.Duration.between(instant, today).toMinutes()
    return when {
        minutes < 1 -> s.remoteForumJustNow
        minutes < 60 -> s.remoteForumMinutesAgo(minutes)
        minutes < 1440 -> s.remoteForumHoursAgo(minutes / 60)
        minutes < 2880 -> s.commonYesterday
        minutes < 43200 -> s.remoteForumDaysAgo(minutes / 1440)
        else -> {
            val zone = ZoneId.systemDefault()
            val date = instant.atZone(zone)
            if (date.year == today.atZone(zone).year) s.commonMonthDay(date.monthValue.toString(), date.dayOfMonth.toLong())
            else s.remoteForumYearDate(date.year.toLong(), date.monthValue.toString(), date.dayOfMonth.toLong())
        }
    }
}

/** Scope both row identity and sign-out to this exact successful directory read. */
internal class SignedDevices(
    private val carrier: DshCarrier,
    val host: String,
    val currentId: String?,
    rows: List<SignedDevice>,
    poll: Long,
) {
    val intervalMs = poll.coerceIn(5_000L, 600_000L)
    val devices = rows.sortedWith(compareBy<SignedDevice> {
        when {
            it.id == currentId -> 0
            it.live -> 1
            else -> 2
        }
    }.thenByDescending { it.login ?: 0L })

    fun allows(row: SignedDevice) = row.id != currentId && devices.any { it === row } &&
        carrier.allowsEndpoint(DEVICE_LOGOUT)

    suspend fun signOut(row: SignedDevice): DeviceSignOut {
        check(allows(row))
        val value = carrier.deviceRequest(DEVICE_LOGOUT, buildJsonObject { put("deviceId", row.id) })
        val status = value.deviceText("status")
        if (status == "rejected") return when (value.deviceText("reason")) {
            "not-found" -> DeviceSignOut.Missing
            "in-progress" -> DeviceSignOut.Pending
            else -> DeviceSignOut.Unsupported
        }
        if (value.deviceText("deviceId") != row.id) invalidDevice()
        value.deviceArray("issuers").forEach {
            val issuer = it as? JsonObject ?: invalidDevice()
            issuer.deviceText("issuer")
            issuer.deviceText("state")
        }
        return when (status) {
            "completed" -> DeviceSignOut.Completed
            "failed" -> DeviceSignOut.Unconfirmed
            else -> invalidDevice()
        }
    }
}

internal enum class DeviceSignOut {
    Completed, Unconfirmed, Missing, Pending, Unsupported, Failed;

    fun message(s: L10n, label: String) = when (this) {
        Completed -> s.devicesSignedOut(label)
        Unconfirmed -> s.devicesSignOutUnconfirmed(label)
        Missing -> s.devicesSignOutNotFound
        Pending -> s.devicesSignOutInProgress
        Unsupported -> s.devicesSignOutUnsupported
        Failed -> s.devicesSignOutFailed
    }
}

private suspend fun DshCarrier.deviceRequest(endpoint: String, args: JsonObject): JsonObject =
    when (val reply = call(endpoint, args)) {
        is DshRpcResult.Ok -> reply.value as? JsonObject ?: invalidDevice()
        is DshRpcResult.Error -> throw reply.error
    }

/** preferenceHostId() intentionally reads only hostId. The management page requires a complete
 * snapshot including this device and must distinguish a denied route from a failed live read. */
internal suspend fun DshCarrier.signedDevices(current: () -> Boolean = { true }): SignedDevices? =
    readWhenReady(current, optionalRoute = true) { readDeviceDirectory() }

private suspend fun DshCarrier.readDeviceDirectory(): SignedDevices? {
    if (!allowsEndpoint(DEVICE_LIST)) return null
    val value = try {
        deviceRequest(DEVICE_LIST, JsonObject(emptyMap()))
    } catch (error: DshHttpException) {
        if (error.statusCode == 404) return null
        throw error
    } catch (error: DshRemoteException) {
        if (error.code == "gateway/invocation-unavailable" &&
            error.details?.get("endpoint") == JsonPrimitive(DEVICE_LIST)) return null
        if (kind == "remote-relay" && error.code == "METHOD_NOT_ALLOWED") return null
        throw error
    }
    val rows = value.deviceArray("devices").map { raw ->
        val row = raw as? JsonObject ?: invalidDevice()
        val states = row.deviceArray("states").map {
            val state = it as? JsonObject ?: invalidDevice()
            state.deviceOptional("streamId")
            state.deviceText("source") to state.deviceText("status")
        }
        val browser = row["browser"]?.takeUnless { it == JsonNull }?.let {
            val agent = it as? JsonObject ?: invalidDevice()
            agent.deviceText("name") + agent.deviceOptional("version")?.let { version -> " $version" }.orEmpty()
        }
        val platform = row.deviceOptional("platform")
        val version = row.deviceOptional("platformVersion")
        row["attributes"]?.let { if (it != JsonNull && it !is JsonObject) invalidDevice() }
        SignedDevice(
            row.deviceText("id").takeIf(String::isNotBlank) ?: invalidDevice(),
            row.deviceText("kind"),
            (row["secure"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: invalidDevice(),
            ("dsh/gateway" to "live") in states,
            row.deviceOptional("model"),
            browser,
            if (platform != null && version != null) "$platform $version" else platform,
            row["lastLoginAt"]?.takeUnless { it == JsonNull }?.let { row.deviceLong("lastLoginAt") },
        )
    }
    if (rows.distinctBy { it.id }.size != rows.size) invalidDevice()
    return SignedDevices(this, value.deviceText("hostId"), value.deviceOptional("currentDeviceId"),
        rows, value.deviceLong("pollIntervalMs"))
}

private fun JsonObject.deviceArray(key: String) = this[key] as? JsonArray ?: invalidDevice()
private fun JsonObject.deviceLong(key: String) = (this[key] as? JsonPrimitive)
    ?.takeUnless { it.isString }?.content?.toLongOrNull() ?: invalidDevice()
private fun JsonObject.deviceText(key: String) = (this[key] as? JsonPrimitive)
    ?.takeIf { it.isString }?.content ?: invalidDevice()
private fun JsonObject.deviceOptional(key: String) = this[key]?.takeUnless { it == JsonNull }?.let { deviceText(key) }
private fun invalidDevice(): Nothing = throw DshProtocolException("Invalid device hub reply")
