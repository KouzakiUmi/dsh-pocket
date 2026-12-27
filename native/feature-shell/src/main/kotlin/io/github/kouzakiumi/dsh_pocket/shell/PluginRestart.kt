package io.github.kouzakiumi.dsh_pocket.shell

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Called after explicit confirmation. A stale page, session or engine must never restart its replacement. */
internal fun pluginRestart(host: ManagedEngineHost?, current: () -> Boolean): (suspend () -> Unit)? {
    if (host !is EngineRecoveryHost || !current()) return null
    return {
        check(current())
        val expected = withContext(Dispatchers.IO) { host.read() }
        check(current() && !expected.safe && expected.allows(EngineRecovery.Restart))
        host.recover(expected, EngineRecovery.Restart)
    }
}
