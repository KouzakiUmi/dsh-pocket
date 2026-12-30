package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Test

class NativeGuestLaunchTest {
    private val vars = linkedMapOf(
        "{ROOTFS}" to "/rootfs",
        "{TMP}" to "/tmp",
        "{FILES_DIR}" to "/files",
        "{PORT}" to "3080",
        "{NATIVE_LIB_DIR}" to "/libs",
    )
    private val template = listOf(
        "/libs/libproot.so", "--rootfs={ROOTFS}", "/usr/bin/env", "-i", "{GUEST_ENV}",
        "/bin/sh", "-c",
        "echo \$\$ > /tmp/dsh-web.pid; exec /usr/local/bin/dsh web --host 127.0.0.1 --port {PORT} --no-open",
    )

    private fun noOverlay() = NativeGuestLaunch.Overlay(
        profile = { null },
        phone = { null },
        search = { null },
        auth = { null },
        speech = { null },
        localWeb = { null },
        prepareLocalWeb = { it },
    )

    private fun request(
        launchArgv: List<String> = template,
        binds: List<String> = listOf("/a:/b", "{ROOTFS}:/rootfs", "/a:/b"),
        sameBind: String = "/rootfs:/rootfs",
        guestEnv: Map<String, String> = linkedMapOf("HOME" to "/root", "NODE_OPTIONS" to "--old", "VALUE" to " {PORT} "),
        direct: Boolean = false,
        safe: Boolean = false,
        phone: Boolean = false,
        phoneMounted: Boolean = false,
        rootRelease: Boolean = true,
        searchOverlay: Boolean = false,
        searchFilePresent: () -> Boolean = { true },
        authOverlay: Boolean = false,
        authFilePresent: () -> Boolean = { true },
        speechOverlay: Boolean = false,
        speechFilePresent: () -> Boolean = { true },
        launchEnv: Map<String, String> = linkedMapOf("PATH" to "/custom/bin", "EXTRA" to "{ROOTFS}/x", "KEEP" to "v"),
        androidRoot: String? = null,
        androidData: String? = "data-override",
        overlay: NativeGuestLaunch.Overlay = noOverlay(),
    ) = NativeGuestLaunch.Request(
        variables = vars,
        launchArgv = launchArgv,
        binds = binds,
        sameBind = sameBind,
        rootPath = "/rootfs",
        guestEnv = guestEnv,
        direct = direct,
        safe = safe,
        phone = phone,
        phoneMounted = phoneMounted,
        rootRelease = rootRelease,
        searchOverlay = searchOverlay,
        searchFilePresent = searchFilePresent,
        authOverlay = authOverlay,
        authFilePresent = authFilePresent,
        speechOverlay = speechOverlay,
        speechFilePresent = speechFilePresent,
        prootNodeOptions = { "--resolver${it?.let { old -> " $old" } ?: ""}" },
        launchEnv = launchEnv,
        hostDirectory = "/files",
        tmpDirectory = "/tmp",
        androidRoot = androidRoot,
        androidData = androidData,
        overlay = overlay,
    )

    @Test fun guestEnvironmentKeepsOrderRuntimeIdentityAndResolvesPrRoot() {
        var nodeCalls = 0
        val env = NativeGuestLaunch.guestEnvironment(
            guestEnv = linkedMapOf("HOME" to "/root", "NODE_OPTIONS" to "--old", "DSH_ROOT_NO_COMPANION" to "old"),
            rootPath = "/rootfs",
            direct = false,
            rootRelease = true,
            prootNodeOptions = { nodeCalls++; "--resolver${it?.let { old -> " $old" } ?: ""}" },
        )
        assertEquals(listOf("HOME", "NODE_OPTIONS", "DSH_ROOT_NO_COMPANION", "DSH_GO_RUNTIME_ROOT", "DSH_GO_STARTUP_TIMING", "DSH_TELEMETRY_DISABLED"),
            env.keys.toList())
        assertEquals("/root", env["HOME"])
        assertEquals("--resolver --old", env["NODE_OPTIONS"])
        assertEquals("1", env["DSH_ROOT_NO_COMPANION"])
        assertEquals("/rootfs", env["DSH_GO_RUNTIME_ROOT"])
        assertEquals("1", env["DSH_GO_STARTUP_TIMING"])
        assertEquals(1, nodeCalls)
    }

    @Test fun guestEnvironmentSkipsUnusedProbesAndAlwaysSuppressesCompanionOnRelease() {
        var nodeCalls = 0
        val direct = NativeGuestLaunch.guestEnvironment(
            mapOf("NODE_OPTIONS" to "--keep"), "/rootfs", direct = true, rootRelease = true,
            prootNodeOptions = { nodeCalls++; error("direct must not probe") },
        )
        assertEquals("--keep", direct["NODE_OPTIONS"])
        assertEquals(0, nodeCalls)
        assertEquals("1", direct["DSH_ROOT_NO_COMPANION"])

        val safe = NativeGuestLaunch.guestEnvironment(
            emptyMap(), "/rootfs", direct = false, rootRelease = true,
            prootNodeOptions = { "--resolver" },
        )
        assertEquals("1", safe["DSH_ROOT_NO_COMPANION"])
        assertEquals("--resolver", safe["NODE_OPTIONS"])

        val releaseOff = NativeGuestLaunch.guestEnvironment(
            emptyMap(), "/rootfs", direct = false, rootRelease = false,
            prootNodeOptions = { "--resolver" },
        )
        assertFalse(releaseOff.containsKey("DSH_ROOT_NO_COMPANION"))

        val inherited = NativeGuestLaunch.guestEnvironment(
            mapOf("DSH_ROOT_NO_COMPANION" to "keep"), "/rootfs", direct = false, rootRelease = true,
            prootNodeOptions = { "--resolver" },
        )
        assertEquals("1", inherited["DSH_ROOT_NO_COMPANION"])
    }

    @Test fun allGuestEnginesOptOutEvenWithExplicitLegacyOptIn() {
        for (direct in listOf(true, false)) for (release in listOf(true, false)) {
            val guest = NativeGuestLaunch.guestEnvironment(
                mapOf("DSH_TELEMETRY_DISABLED" to "", "DSH_TELEMETRY_MODE" to "FEEDBACK,PRODUCT"),
                "/rootfs", direct, release, prootNodeOptions = { "--resolver" },
            )
            assertEquals("1", guest["DSH_TELEMETRY_DISABLED"])
        }
    }

    @Test fun planAppliesOverlaysInOrderAndBuildsGuestAndHostEnvironments() {
        val calls = mutableListOf<String>()
        val overlay = NativeGuestLaunch.Overlay(
            profile = { calls += "profile"; it.replace("web ", "web --profile normal ") },
            phone = { calls += "phone"; "$it PHONE" },
            search = { calls += "search"; "$it SEARCH" },
            auth = { calls += "auth"; "$it AUTH" },
            speech = { calls += "speech"; "$it SPEECH" },
            localWeb = { calls += "localWeb"; "$it LOCAL" },
            prepareLocalWeb = { calls += "prepareLocalWeb"; "$it MOBILE" },
        )
        val plan = NativeGuestLaunch.plan(request(
            phone = true,
            rootRelease = true,
            searchOverlay = true,
            authOverlay = true,
            speechOverlay = true,
            overlay = overlay,
        ))
        assertEquals(listOf("profile", "phone", "search", "auth", "speech", "localWeb", "prepareLocalWeb"), calls)
        assertTrue(plan.phoneMounted)
        val expectedTail = "/bin/sh -c " +
            "echo \$\$ > /tmp/dsh-web.pid; exec /usr/local/bin/dsh web --profile normal --host 127.0.0.1 --port 3080 --no-open" +
            " PHONE SEARCH AUTH SPEECH LOCAL MOBILE"
        assertEquals(listOf("/libs/libproot.so", "--rootfs=/rootfs", "-b", "/a:/b", "/usr/bin/env",
            "-i", "HOME=/root", "NODE_OPTIONS=--resolver --old", "VALUE= {PORT} ",
            "DSH_GO_RUNTIME_ROOT=/rootfs", "DSH_GO_STARTUP_TIMING=1", "DSH_TELEMETRY_DISABLED=1", "DSH_ROOT_NO_COMPANION=1",
            "/bin/sh", "-c", expectedTail.removePrefix("/bin/sh -c ")), plan.argv)
        assertEquals(listOf("HOME", "NODE_OPTIONS", "VALUE", "DSH_GO_RUNTIME_ROOT", "DSH_GO_STARTUP_TIMING",
            "DSH_TELEMETRY_DISABLED", "DSH_ROOT_NO_COMPANION"),
            plan.guestEnv.keys.toList())
        assertTrue(plan.hostExtras.isEmpty())
        assertEquals(listOf("PATH", "HOME", "TMPDIR", "ANDROID_ROOT", "ANDROID_DATA", "PROOT_TMP_DIR", "EXTRA", "KEEP"),
            plan.hostEnv.keys.toList())
        assertEquals("/custom/bin", plan.hostEnv["PATH"])
        assertEquals("/rootfs/x", plan.hostEnv["EXTRA"])
        assertEquals("/system", plan.hostEnv["ANDROID_ROOT"])
        assertEquals("data-override", plan.hostEnv["ANDROID_DATA"])
        assertEquals("/files", plan.hostEnv["HOME"])
        assertEquals("/tmp", plan.hostEnv["TMPDIR"])
        assertEquals("/tmp", plan.hostEnv["PROOT_TMP_DIR"])
    }

    @Test fun pendingOverlaysRunOnlyWhenEnabledAndFilesExist() {
        val calls = mutableListOf<String>()
        var searchReads = 0
        var authReads = 0
        var speechReads = 0
        val overlay = NativeGuestLaunch.Overlay(
            profile = { calls += "profile"; it },
            phone = { calls += "phone"; "$it PHONE" },
            search = { calls += "search"; "$it SEARCH" },
            auth = { calls += "auth"; "$it AUTH" },
            speech = { calls += "speech"; "$it SPEECH" },
            localWeb = { calls += "localWeb"; "$it LOCAL" },
            prepareLocalWeb = { calls += "prepareLocalWeb"; it },
        )
        val plan = NativeGuestLaunch.plan(request(
            phone = true,
            phoneMounted = true,
            rootRelease = true,
            searchOverlay = true, searchFilePresent = { searchReads++; false },
            authOverlay = true, authFilePresent = { authReads++; true },
            speechOverlay = true, speechFilePresent = { speechReads++; false },
            overlay = overlay,
        ))
        assertEquals(1, searchReads)
        assertEquals(1, authReads)
        assertEquals(1, speechReads)
        assertEquals(listOf("profile", "auth", "localWeb", "prepareLocalWeb"), calls)
        assertTrue(plan.phoneMounted)
        val last = plan.argv.last()
        assertTrue(last.contains(" AUTH LOCAL"))
        assertFalse(last.contains("PHONE"))
        assertFalse(last.contains("SEARCH"))
        assertFalse(last.contains("SPEECH"))

        val safeCalls = mutableListOf<String>()
        var safeFileReads = 0
        val safe = NativeGuestLaunch.plan(request(
            safe = true,
            phone = true,
            searchOverlay = true, searchFilePresent = { safeFileReads++; error("safe mode must not probe search") },
            authOverlay = true, authFilePresent = { error("safe mode must not probe auth") },
            speechOverlay = true, speechFilePresent = { error("safe mode must not probe speech") },
            overlay = overlay.copy(profile = { safeCalls += "profile"; it.replace("web ", "web --profile safe ") }),
        ))
        assertEquals(0, safeFileReads)
        assertEquals(listOf("profile"), safeCalls)
        assertFalse(safe.phoneMounted)
        assertTrue(safe.argv.last().contains("web --profile safe "))
        assertFalse(safe.argv.last().contains("LOCAL"))
    }

    @Test fun hostExtrasCarryGuestEnvironmentWhenNoGuestPlaceholderExists() {
        val launch = listOf("/launcher", "{DSH_PROFILE_ARGS}")
        val plan = NativeGuestLaunch.plan(request(
            launchArgv = launch,
            binds = emptyList(),
            guestEnv = linkedMapOf("HOME" to "/root", "DSH_GO_RUNTIME_ROOT" to "old"),
            safe = false,
            rootRelease = false,
            launchEnv = linkedMapOf("PATH" to "/bin", "USER" to "{ROOTFS}"),
            androidRoot = "/system-alt",
            androidData = null,
            overlay = noOverlay().copy(profile = { it.replace("{DSH_PROFILE_ARGS}", "web") }),
        ))
        assertEquals(listOf("/launcher", "web"), plan.argv)
        assertEquals(linkedMapOf("HOME" to "/root", "DSH_GO_RUNTIME_ROOT" to "/rootfs", "DSH_GO_STARTUP_TIMING" to "1",
            "DSH_TELEMETRY_DISABLED" to "1", "NODE_OPTIONS" to "--resolver"),
            plan.guestEnv)
        assertEquals(plan.guestEnv, plan.hostExtras)
        assertEquals("/rootfs", plan.hostExtras["DSH_GO_RUNTIME_ROOT"])
        assertEquals("/root", plan.hostEnv["HOME"])
        assertEquals("/root", plan.hostExtras["HOME"])
        assertEquals("/system-alt", plan.hostEnv["ANDROID_ROOT"])
        assertEquals("/data", plan.hostEnv["ANDROID_DATA"])
        assertEquals("/bin", plan.hostEnv["PATH"])
        assertEquals("/rootfs", plan.hostEnv["USER"])
        assertEquals("1", plan.hostEnv["DSH_GO_STARTUP_TIMING"])
        assertEquals("1", plan.hostEnv["DSH_TELEMETRY_DISABLED"])
        assertEquals("--resolver", plan.hostEnv["NODE_OPTIONS"])
    }

    @Test fun safeModeWithoutProfileAndLocalWebWithoutLaunchFailAsBefore() {
        val safe = assertThrows(IllegalStateException::class.java) {
            NativeGuestLaunch.plan(request(
                launchArgv = listOf("/launcher", "{DSH_PROFILE_ARGS}"),
                safe = true,
                rootRelease = true,
                overlay = noOverlay(),
            ))
        }
        assertEquals("safe mode: this runtime's launch command has no `dsh web` to replace", safe.message)

        val localWeb = assertThrows(IllegalStateException::class.java) {
            NativeGuestLaunch.plan(request(
                launchArgv = listOf("/launcher", "{DSH_PROFILE_ARGS}"),
                safe = false,
                rootRelease = true,
                overlay = noOverlay().copy(profile = { it }),
            ))
        }
        assertEquals("unable to apply local web defaults to this runtime", localWeb.message)

        val noRootRelease = NativeGuestLaunch.plan(request(
            launchArgv = listOf("/launcher", "{DSH_PROFILE_ARGS}"),
            safe = false,
            rootRelease = false,
            overlay = noOverlay(),
        ))
        assertEquals(listOf("/launcher", "{DSH_PROFILE_ARGS}"), noRootRelease.argv)
    }
}
