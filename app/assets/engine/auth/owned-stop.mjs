// Private, one-way App -> this unprivileged Node process. No public listener, path, PID or remote method.
import { createConnection } from 'node:net'

export const OWNER_ENV = 'DSH_GO_STOP_ADDRESS'
export function attachOwnedStop(address) {
  if (typeof address !== 'string' || !/^dsh-go-stop-[0-9a-f]{32}$/.test(address)) return () => {}
  let used = false, buffer = ''
  const socket = createConnection({path: '\0' + address})
  socket.unref()
  socket.on('error', () => { socket.destroy() })
  socket.on('data', chunk => {
    if (used || buffer.length + chunk.length > 5) { socket.destroy(); return }
    buffer += chunk.toString('latin1')
    if (!'stop\n'.startsWith(buffer)) { socket.destroy(); return }
    if (buffer !== 'stop\n') return
    used = true
    // SIGTERM is the shipped CLI's normal, bounded shutdown. Only signal ourselves.
    // No action on disconnect, disposal, errors, ordinary App startup, or malformed input.
    socket.end('ok\n')
    process.kill(process.pid,'SIGTERM')
  })
  return () => { used = true; socket.destroy() }
}
