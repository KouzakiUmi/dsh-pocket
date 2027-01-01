package io.github.kouzakiumi.dsh_pocket.settings

import io.github.kouzakiumi.dsh_pocket.core.platform.l10n.*
import io.github.kouzakiumi.dsh_pocket.core.protocol.*
import kotlin.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class DevicesLogicTest {
    private val s = L10n.of(L10nLocale.En)
    private val list = """{"hostId":"host","currentDeviceId":"self","pollIntervalMs":100,
        "devices":[
            {"id":"inactive","kind":"plugin","secure":false,"lastLoginAt":0,"states":[{"source":"plugin","status":"live"}]},
            {"id":"other","kind":"desktop","secure":true,"model":"Mac","platform":"macOS","platformVersion":"15",
              "browser":{"name":"Safari","version":"16"},"states":[{"source":"dsh/gateway","status":"live"}]},
            {"id":"self","kind":"phone","secure":true,"model":"Phone","states":[]},
            {"id":"newer","kind":"browser","browser":{"name":"Firefox","version":"140"},"secure":true,
              "lastLoginAt":1,"states":[]}
        ]}"""

    private inner class Host(override val kind: String = "http") : DshCarrier {
        val writes = mutableListOf<JsonObject>()
        var reply = DshRpcResult.Ok(Json.parseToJsonElement(list)) as DshRpcResult
        var logout = """{"status":"completed","deviceId":"other","issuers":[{"issuer":"host","state":"revoked"}]}"""
        override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
            return when (endpoint) {
                "deviceHub/list" -> { assertTrue(args.isEmpty()); reply }
                "deviceHub/requestLogout" -> { writes += args; DshRpcResult.Ok(Json.parseToJsonElement(logout)) }
                else -> error("Unexpected call")
            }
        }
        override suspend fun openLink(options: DshMuxOptions): DshMuxLink = error("Unexpected stream")
    }

    @Test fun sortsSelfThenPresenceThenLoginAndUsesTheOriginalPresentationRules() = runBlocking {
        val host = Host()
        val snapshot = host.signedDevices()!!
        assertEquals(5_000L, snapshot.intervalMs)
        assertEquals(listOf("self", "other", "newer", "inactive"), snapshot.devices.map { it.id })
        val (self, mac, firefox, other) = snapshot.devices
        assertEquals(s.devicesThisDevice, self.details(s, true, false))
        assertEquals(s.devicesOnline + " · macOS 15 · Safari 16", mac.details(s, false, false))
        assertEquals("Firefox 140", firefox.label(s))
        assertEquals(s.devicesKindOther, other.label(s))
        assertEquals(s.devicesInsecure + " · " + s.devicesLastSignIn(s.commonYesterday),
            other.details(s, false, false, 86_400_000L))
        host.reply = DshRpcResult.Ok(Json.parseToJsonElement(list.replace(":100,", ":99999999,")))
        assertEquals(600_000L, host.signedDevices()!!.intervalMs)
    }

    @Test fun coldDirectoryRetriesButLogoutIsNeverReplayed(): Unit = runBlocking(HostReadDelay {}) {
        val host = Host()
        var reads = 0
        var writes = 0
        val carrier = object : DshCarrier by host {
            override suspend fun call(endpoint: String, args: JsonObject, timeout: Duration?): DshRpcResult {
                if (endpoint == "deviceHub/requestLogout") {
                    writes++
                    throw DshHttpException(503, "lost")
                }
                if (++reads <= 3) return DshRpcResult.Error(DshRemoteException("gateway/not-ready", "cold"))
                return host.call(endpoint, args, timeout)
            }
        }
        val snapshot = carrier.signedDevices()!!
        assertEquals(4, reads)
        assertTrue(runCatching { snapshot.signOut(snapshot.devices[1]) }.exceptionOrNull() is DshHttpException)
        assertEquals(1, writes)
    }

    @Test fun onlyAnExactOptionalRouteAbsenceOrRelayDenialHidesTheDirectory() = runBlocking(
        HostReadDelay { fail("unexpected wait") },
    ) {
        val host = Host()
        val denied = DshRpcResult.Error(DshRemoteException("METHOD_NOT_ALLOWED", "private"))
        host.reply = denied
        assertTrue(runCatching { host.signedDevices() }.exceptionOrNull() is DshRemoteException)
        assertNull(Host("remote-relay").also { it.reply = denied }.signedDevices())
        fun absent(endpoint: String) = DshRpcResult.Error(DshRemoteException("gateway/invocation-unavailable", "",
            buildJsonObject { put("endpoint", endpoint) }))
        host.reply = absent("other")
        assertTrue(runCatching { host.signedDevices() }.exceptionOrNull() is DshRemoteException)
        host.reply = absent("deviceHub/list")
        assertNull(host.signedDevices())
        for (malformed in listOf(list.replace("secure\":true", "secure\":\"true\""),
            list.replace("inactive", "self"), list.replace("states\":[]", "states\":{}"))) {
            host.reply = DshRpcResult.Ok(Json.parseToJsonElement(malformed))
            assertTrue(runCatching { host.signedDevices() }.exceptionOrNull() is DshProtocolException)
        }
    }

    @Test fun selfAndStaleRowsCannotDispatchAndOnlyTheMatchingCompletionIsTrusted() = runBlocking {
        val host = Host()
        val before = host.signedDevices()!!
        val current = host.signedDevices()!!
        assertTrue(runCatching { current.signOut(current.devices.first()) }.isFailure)
        assertTrue(runCatching { current.signOut(before.devices[1]) }.isFailure)
        assertTrue(host.writes.isEmpty())
        val device = current.devices[1]
        assertEquals(DeviceSignOut.Completed, current.signOut(device))
        assertEquals(buildJsonObject { put("deviceId", "other") }, host.writes.single())
        host.logout = host.logout.replace("completed", "failed")
        assertEquals(DeviceSignOut.Unconfirmed, current.signOut(device))
        host.logout = host.logout.replace("failed", "completed").replace("other", "self")
        assertTrue(runCatching { current.signOut(device) }.exceptionOrNull() is DshProtocolException)
        host.logout = """{"status":"rejected","reason":"in-progress"}"""
        assertEquals(DeviceSignOut.Pending, current.signOut(device))
        host.logout = """{"status":"rejected","reason":"not-found"}"""
        assertEquals(DeviceSignOut.Missing, current.signOut(device))
        host.logout = """{"status":"rejected","reason":"future"}"""
        assertEquals(DeviceSignOut.Unsupported, current.signOut(device))
        assertEquals(6, host.writes.size)
    }
}
