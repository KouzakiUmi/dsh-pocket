// Only the PRoot web entry point loads this explicitly. Do not claim child
// processes or workers inheriting process.execArgv. The Android owner removed
// the previous pid file before launching and revalidates ownership before stop.
import { writeFileSync } from 'node:fs';
import { isMainThread } from 'node:worker_threads';

export function publishWebPid(argv, pidFile, pid) {
  if (!isMainThread || argv[1] !== '/opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js' || argv[2] !== 'web') return;
  writeFileSync(pidFile, String(pid) + '\n', {flag: 'wx', mode: 0o600});
}

publishWebPid(process.argv, '/tmp/dsh-web.pid', process.pid);
