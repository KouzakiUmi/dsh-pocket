package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppAuthGuestTest {
    @Test fun releaseMountsOnlyWindowsAndNeverInjectsIntoSafeMode() {
        assertEquals(listOf("windows.mjs", "personal-context.mjs", "owned-stop.mjs"), AppAuthGuest.modules(true))
        assertTrue(AppAuthGuest.patchYaml(true).endsWith("name: /opt/dsh-app/auth/windows.mjs\n"))
        assertTrue(AppAuthGuest.modules(false).containsAll(AppAuthGuest.modules(true) + listOf("index.mjs", "bridge.mjs")))
        assertTrue(AppAuthGuest.patchYaml(false).endsWith("name: /opt/dsh-app/auth/index.mjs\n"))
        val web = "exec /usr/local/bin/dsh web --patch /etc/dsh-app/dsh-web.patch.yml"
        assertEquals("$web --patch ${AppAuthGuest.PATCH}", AppAuthGuest.launchArg(web))
        assertNull(AppAuthGuest.launchArg("$web --profile safe"))
    }
}
