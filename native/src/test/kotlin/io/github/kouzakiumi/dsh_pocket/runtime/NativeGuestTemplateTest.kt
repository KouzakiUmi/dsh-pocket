package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Test

class NativeGuestTemplateTest {
    private val planner = NativeGuestTemplate(mapOf("{ROOTFS}" to "/r", "{PORT}" to "3080"))
    private val guest = mapOf("K" to " = {PORT} ", "EMPTY" to "")

    @Test fun mountsAreOrderedBeforeEnvAndValuesStayLiteral() {
        val original = listOf("libproot.so", "--rootfs={ROOTFS}", "/usr/bin/env", "-i", "K=old",
            "{GUEST_ENV}", "/bin/sh", "-c", "exec /usr/local/bin/dsh web --port {PORT}")
        val seen = mutableListOf<String>()
        val launch = planner.assemble(original,
            listOf("/a:/b", "{ROOTFS}:{ROOTFS}", "/a:/b", "/v:{PORT}", "/r:/r"), "/r:/r", guest) {
            seen.add(it)
            it.replace("web ", "web --patch /app ")
        }
        assertEquals(listOf(original.last()), seen)
        assertEquals(listOf("libproot.so", "--rootfs=/r", "-b", "/a:/b", "-b", "/v:{PORT}", "/usr/bin/env",
            "-i", "K=old", "K= = {PORT} ", "EMPTY=", "/bin/sh", "-c",
            "exec /usr/local/bin/dsh web --patch /app --port 3080"), launch.argv)
        assertTrue(launch.hostExtras.isEmpty())
    }

    @Test fun legacyHostEnvironmentAndRescueProfile() {
        val launch = planner.assemble(listOf("/launcher", "{DSH_PROFILE_ARGS}"), emptyList(), "/r:/r", guest) {
            "--profile dsh-app-safe"
        }
        assertEquals(listOf("/launcher", "--profile dsh-app-safe"), launch.argv)
        assertEquals(guest, launch.hostExtras)
    }
}
