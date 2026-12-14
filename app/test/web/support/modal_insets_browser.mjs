// Read one fixture result over an isolated Chromium process's private pipe.
// Some headless-shell distributions ignore --dump-dom. No network debugging
// port, installed browser profile, external test framework or account needed.
import { spawn } from 'node:child_process';
import { once } from 'node:events';

const [binary, page, profile] = process.argv.slice(2);
const child = spawn(binary, ['--headless', '--disable-gpu', '--disable-background-networking', '--disable-dev-shm-usage',
  '--remote-debugging-pipe', '--window-size=1000,950', `--user-data-dir=${profile}`, 'about:blank'],
  { stdio: ['ignore', 'ignore', 'inherit', 'pipe', 'pipe'] });
let id = 0, buffer = '';
const pending = new Map();
function call(method, params, sessionId) {
  return new Promise((resolve, reject) => {
    if (child.exitCode !== null || child.signalCode !== null) { reject(Error('Chromium exited')); return; }
    pending.set(++id, { resolve, reject });
    child.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + '\0');
  });
}
child.stdio[4].setEncoding('utf8').on('data', value => {
  buffer += value;
  for (let end; (end = buffer.indexOf('\0')) !== -1;) {
    const msg = JSON.parse(buffer.slice(0, end)); buffer = buffer.slice(end + 1);
    const waiter = pending.get(msg.id);
    if (!waiter) continue;
    pending.delete(msg.id);
    if (msg.error) waiter.reject(Error(msg.error.message)); else waiter.resolve(msg.result);
  }
});
child.on('exit', () => { for (const p of pending.values()) p.reject(Error('Chromium exited')); });
const exit = once(child, 'close');
const deadline = setTimeout(() => child.kill('SIGKILL'), 15_000);
try {
  const { targetId } = await call('Target.createTarget', { url: 'about:blank' });
  const { sessionId } = await call('Target.attachToTarget', { targetId, flatten: true });
  await call('Page.navigate', { url: page }, sessionId);
  for (;;) {
    const { result } = await call('Runtime.evaluate', { expression: 'document.getElementById("result")?.textContent',
      returnByValue: true }, sessionId);
    if (typeof result.value === 'string' && /^(PASS|FAIL)/.test(result.value)) { console.log(result.value); break; }
    await new Promise(resolve => setTimeout(resolve, 30));
  }
} finally {
  if (child.exitCode === null && child.signalCode === null) child.kill();
  await exit; clearTimeout(deadline);
}
