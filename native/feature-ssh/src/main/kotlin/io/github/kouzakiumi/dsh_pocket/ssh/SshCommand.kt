package io.github.kouzakiumi.dsh_pocket.ssh

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.Session
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/** Execution-host channels share only the authenticated login, never a PTY, shell or tunnel. */
internal interface SshExecTransport : SshLogin {
    suspend fun execute(command: String): SshCommand
}

internal interface SshCommand {
    suspend fun read(stderr: Boolean, buffer: ByteArray): Int
    suspend fun write(bytes: ByteArray)
    suspend fun eof()
    suspend fun exitCode(): Int?
    suspend fun close()
}

internal suspend fun openCommand(session: Session, command: String): SshCommand {
    val channel = session.openChannel("exec") as ChannelExec
    try {
        channel.setCommand(command)
        channel.setPty(false)
        val stdout = channel.inputStream
        val stderr = channel.errStream
        val stdin = channel.outputStream
        runInterruptible(Dispatchers.IO) { channel.connect(30_000) }
        return object : SshCommand {
            private val errors = stderr
            override suspend fun read(stderr: Boolean, buffer: ByteArray): Int =
                runInterruptible(Dispatchers.IO) { (if (stderr) errors else stdout).read(buffer) }

            override suspend fun write(bytes: ByteArray) {
                runInterruptible(Dispatchers.IO) {
                    stdin.write(bytes)
                    stdin.flush()
                }
            }

            override suspend fun eof() {
                runInterruptible(Dispatchers.IO) { stdin.close() }
            }

            override suspend fun exitCode(): Int? {
                while (!channel.isClosed) delay(30)
                return channel.exitStatus.takeUnless { it == -1 }
            }

            override suspend fun close() {
                withContext(NonCancellable + Dispatchers.IO) { channel.disconnect() }
            }
        }
    } catch (failure: Throwable) {
        withContext(NonCancellable + Dispatchers.IO) { channel.disconnect() }
        throw failure
    }
}
