package io.github.kouzakiumi.dsh_pocket.runtime

import org.junit.Assert.*
import org.junit.Test

class NativeProotLaunchTest {
    private val prefix = listOf("/app/libproot.so", "--kill-on-exit", "--rootfs=/guest", "-b",
        "/storage/a:/sdcard", "/usr/bin/env", "-i", "HOME=/root", "NODE_OPTIONS=--dns-result-order=ipv4first",
        "VALUE=space and = sign")
    private val command = "echo \$\$ > /tmp/dsh-web.pid; exec /usr/local/bin/dsh web --patch /etc/one --patch /opt/two --host 127.0.0.1 --port 3030 --no-open"
    private val argv = prefix + listOf("/bin/sh", "-c", command)

    @Test fun keepsTracerEnvironmentAndPatchesButSkipsBothShells() {
        val result = NativeProotLaunch.plan(argv, safe = false, fallback = false) { true }
        assertEquals(prefix + listOf("/opt/node/bin/node", "--import=/opt/dsh-go/direct/proot-pid.mjs",
            "--import=/opt/dsh-go/local-web.mjs", "/opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js",
            "web", "--patch", "/etc/one", "--patch", "/opt/two", "--host", "127.0.0.1", "--port", "3030", "--no-open"), result)
        assertEquals(command, argv.last())
    }

    @Test fun preservesLegacyExecutionForRescueOtherEnginesAndCustomScripts() {
        assertNull(NativeProotLaunch.plan(argv, true, false) { error("safe mode") })
        assertNull(NativeProotLaunch.plan(argv, false, true) { error("fallback") })
        assertNull(NativeProotLaunch.plan(argv, false, false) { false })
        for (other in listOf(emptyList(), listOf("libtawcroot.so") + argv.drop(1),
            argv.filterNot { it == "-i" }, argv.dropLast(1) + (command + " ; echo no"),
            argv.dropLast(1) + command.replace("127.0.0.1", "0.0.0.0"),
            argv.dropLast(1) + command.replace("3030", "65536"),
            argv.dropLast(1) + command.replace("web ", "web --unknown "))) {
            assertNull(NativeProotLaunch.plan(other, false, false) { error("unexpected probe") })
        }
    }
}
