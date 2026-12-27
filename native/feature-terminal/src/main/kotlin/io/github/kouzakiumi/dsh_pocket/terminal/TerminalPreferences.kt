package io.github.kouzakiumi.dsh_pocket.terminal

import io.github.kouzakiumi.dsh_pocket.core.platform.storage.PrefsStore
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Flutter's preferred shell is a hint. The current Host must advertise it on this login. */
interface TerminalPreferences {
    suspend fun shell(): String?
    suspend fun fontSize(): Double?
    suspend fun rememberShell(path: String)
    suspend fun rememberSize(size: Double)
}

internal class TerminalPreferenceStore(private val prefs: PrefsStore) : TerminalPreferences {
    private companion object {
        const val SHELL = "terminal.shell"
        const val FONT = "terminal.fontSize"
        val lock = Mutex()
    }

    private suspend fun <T> read(block: () -> T) = lock.withLock { withContext(Dispatchers.IO) { block() } }
    private suspend fun write(block: () -> Unit) = withContext(NonCancellable) { read(block) }

    override suspend fun shell() = read { prefs.string(SHELL) }
    override suspend fun fontSize() = read { prefs.double(FONT) }
    override suspend fun rememberShell(path: String) = write { prefs.putString(SHELL, path) }
    override suspend fun rememberSize(size: Double) = write { prefs.putDouble(FONT, size) }
}

internal fun terminalFontSize(value: Double?) = value?.takeIf { it.isFinite() }?.coerceIn(8.0, 24.0) ?: 13.0
internal fun terminalPinchSize(value: Double) = (terminalFontSize(value) * 2).roundToInt() / 2.0
