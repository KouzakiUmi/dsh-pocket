// Signing an agent CLI in from DSH Go before any session exists. Codex has a
// device-code flow: the hub runs `codex login --device-auth` and hands the App
// the link and one-time code it prints; the code never enters a session log.
// agy (`agy login --no-browser`) and Claude Code (`claude auth login`) print a
// sign-in link and read a code back: the App opens the link, and the code the
// user brings back goes to the CLI's stdin. pi's CLI needs a terminal, so the
// hub drives pi's own SDK through pi-auth.js: one sign-in per provider, its
// prompts relayed to the App and answered from there.
import { spawn } from 'node:child_process';
import { randomUUID } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync, writeFileSync, accessSync, constants, existsSync, realpathSync, statSync } from 'node:fs';
import http from 'node:http';
import { homedir, tmpdir } from 'node:os';
import { delimiter, isAbsolute, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { stripVTControlCharacters } from 'node:util';
import { bundledClaude } from './claude-sdk.js';
import { AgentError } from './errors.js';
import { cleanAgentDiagnostic } from './diagnostics.js';
import { probeKiroOauth } from './kiro-status.js';
import { TERMINAL_ACP } from './terminal-acp.js';

const DEVICE_URL = 'https://auth.openai.com/codex/device';
const LOGIN_TIMEOUT_MS = 15 * 60_000; // how long Codex 0.177.4's device code lives
const MAX_OUTPUT = 64 * 1024;
const STOP_GRACE_MS = 1000;
const GROUPED = process.platform !== 'win32';
const KIRO_DEVICE_COMMAND = 'kiro-cli login --use-device-flow --license free';
const KIRO_PORTAL_COMMAND = 'kiro-cli login --license free';
const KIRO_PORTAL_START_TIMEOUT_MS = 30_000;
const PERCH_COMMAND = 'perch login';
const DEVIN_COMMAND = 'devin auth login --force-manual-token-flow';
const FAIL_CLOSED_PROXY_ENV = {
  HTTP_PROXY: 'http://127.0.0.1:9', HTTPS_PROXY: 'http://127.0.0.1:9', ALL_PROXY: 'http://127.0.0.1:9',
  http_proxy: 'http://127.0.0.1:9', https_proxy: 'http://127.0.0.1:9', all_proxy: 'http://127.0.0.1:9',
  NO_PROXY: '', no_proxy: '', NO_COLOR: '1', PERCH_NO_UPDATE_NOTIFIER: '1',
};
const CODEX = { backend: 'codex', method: 'device-code', command: 'codex login --device-auth', login: true };
const CLAUDE = { backend: 'claude', method: 'paste-code', command: 'claude auth login', login: true };
const AGY = { backend: 'acp:agy', method: 'paste-code', command: 'agy acp --login', login: true };
const PI = { backend: 'acp:pi', method: 'providers', command: 'pi auth login', login: true };
const SUPPORTED_BACKENDS = new Set(['codex', 'claude', 'acp:agy', 'acp:pi', 'acp:kiro', 'acp:perch', 'acp:devin']);
const PI_HELPER = fileURLToPath(new URL('./pi-auth.js', import.meta.url));
// Compatible endpoints api-keys.js keeps in pi's models.json; listed there, not here.
const PI_OWNED = 'dsh-go-';
const PI_LIST_TIMEOUT_MS = 30_000;
const PI_LINE_MAX = 1 << 20;
// Where a paste-code CLI may send the user: its vendor's own sign-in pages.
const SIGN_IN_HOSTS = { claude: ['claude.com', 'claude.ai', 'platform.claude.com'], 'acp:agy': ['accounts.google.com'] };
const KIRO_SPINNER_LINE = /^[▰▱⠋⠙⠹⠸⠼⠴⠦⠧⠇⠏\s]+(?:Logging in|Opening auth portal and logging in)\.\.\.$/;
const outputTail = output => output.split(/\r?\n/).map(cleanAgentDiagnostic)
  .filter(line => {
    const trimmed = line.trim();
    return trimmed && !KIRO_SPINNER_LINE.test(trimmed);
  }).slice(-20);

const PTY_HELPER_PY = `
import os, pty, select, signal, subprocess, sys, time
cmd = sys.argv[1:]
if not cmd:
    sys.exit(2)
master, slave = pty.openpty()
proc = subprocess.Popen(cmd, stdin=slave, stdout=slave, stderr=slave, close_fds=True)
os.close(slave)
def terminate(_signum, _frame):
    if proc.poll() is None:
        try:
            proc.terminate()
        except ProcessLookupError:
            pass
signal.signal(signal.SIGTERM, terminate)
signal.signal(signal.SIGINT, terminate)
stdin_fd = sys.stdin.fileno()
watch_stdin = True
in_buf = b''
sent = False
def reply_queries(chunk):
    if b'\\x1b]10;?' in chunk:
        os.write(master, b'\\x1b]10;rgb:ffff/ffff/ffff\\x07')
    if b'\\x1b]11;?' in chunk:
        os.write(master, b'\\x1b]11;rgb:0000/0000/0000\\x07')
    if b'\\x1b[6n' in chunk:
        os.write(master, b'\\x1b[1;1R')
    if b'\\x1b[c' in chunk:
        os.write(master, b'\\x1b[?62;c')
try:
    while True:
        fds = [master] + ([stdin_fd] if watch_stdin else [])
        try:
            readable, _, _ = select.select(fds, [], [], 0.1)
        except InterruptedError:
            continue
        if master in readable:
            try:
                chunk = os.read(master, 4096)
            except OSError:
                break
            if not chunk:
                break
            try:
                reply_queries(chunk)
            except OSError:
                pass
            sys.stdout.buffer.write(chunk)
            sys.stdout.buffer.flush()
        if watch_stdin and stdin_fd in readable:
            data = os.read(stdin_fd, 4096)
            if not data:
                watch_stdin = False
                if not sent:
                    line = in_buf.rstrip(b'\\r\\n')
                    if line:
                        os.write(master, line)
                        time.sleep(0.1)
                        os.write(master, b'\\r')
                        sent = True
                    elif proc.poll() is None:
                        try:
                            proc.terminate()
                        except ProcessLookupError:
                            pass
            else:
                in_buf += data
                if b'\\n' in in_buf:
                    line = in_buf.split(b'\\n', 1)[0].rstrip(b'\\r')
                    watch_stdin = False
                    os.write(master, line)
                    time.sleep(0.1)
                    os.write(master, b'\\r')
                    sent = True
        if proc.poll() is not None:
            break
    end = time.time() + 0.15
    while time.time() < end:
        readable, _, _ = select.select([master], [], [], 0.05)
        if not readable:
            break
        try:
            chunk = os.read(master, 4096)
        except OSError:
            break
        if not chunk:
            break
        sys.stdout.buffer.write(chunk)
        sys.stdout.buffer.flush()
finally:
    try:
        os.close(master)
    except OSError:
        pass
rc = proc.wait()
sys.exit(rc if rc >= 0 else 1)
`.trimStart();

function findPython3() {
  if (process.platform === 'win32' || process.env.DSH_LOGIN_NO_PTY === '1') return undefined;
  const dirs = [...(process.env.PATH ?? '').split(delimiter).filter(Boolean),
    '/usr/local/bin', '/usr/bin', '/opt/homebrew/bin', '/bin'];
  for (const dir of [...new Set(dirs)]) {
    const file = join(dir, 'python3');
    try {
      if (!statSync(file).isFile()) continue;
      accessSync(file, constants.X_OK);
      return file;
    } catch { /* Check next directory. */ }
  }
  return undefined;
}

function viewOf(backend) {
  if (backend === 'codex') return CODEX;
  if (backend === 'claude') return CLAUDE;
  if (backend === 'acp:agy') return AGY;
  if (backend === 'acp:pi') return PI;
  if (backend === 'acp:kiro') {
    const providers = process.platform === 'linux'
      ? [{ id: 'portal', name: 'Kiro', signIn: 'browser' }, { id: 'device', name: 'AWS Builder ID', signIn: 'device-code' }]
      : [{ id: 'device', name: 'AWS Builder ID', signIn: 'device-code' }];
    return { backend: 'acp:kiro', method: 'device-code', command: KIRO_DEVICE_COMMAND, login: true, providers };
  }
  if (backend === 'acp:perch') {
    return {
      backend: 'acp:perch', method: 'paste-code', command: PERCH_COMMAND, login: true,
      providers: [
        { id: 'google', name: 'Google', signIn: 'oauth' },
        { id: 'github', name: 'GitHub', signIn: 'oauth' },
      ],
    };
  }
  if (backend === 'acp:devin') {
    return findPython3()
      ? { backend: 'acp:devin', method: 'paste-code', command: DEVIN_COMMAND, login: true }
      : { backend: 'acp:devin', method: 'paste-code', command: DEVIN_COMMAND, login: false, requiresTerminal: true };
  }
  return undefined;
}

// npm's CLI wrapper and its native child share a group, including inherited pipes.
function stopOnAbort(child, signal, timeoutMs) {
  let killTimer, closed = false, stopped = false, finish;
  const done = new Promise(resolve => { finish = resolve; });
  const terminate = name => {
    if (!child.pid) return;
    try {
      if (GROUPED) process.kill(-child.pid, name);
      else child.kill(name);
    } catch (error) { if (error.code !== 'ESRCH') child.emit('error', error); }
  };
  const groupAlive = () => {
    try { process.kill(-child.pid, 0); return true; }
    catch (error) { return error.code !== 'ESRCH'; }
  };
  const stop = () => {
    if (stopped) return;
    stopped = true;
    terminate('SIGTERM');
    killTimer = setTimeout(() => {
      killTimer = undefined;
      terminate('SIGKILL');
      if (closed) finish();
    }, STOP_GRACE_MS);
    killTimer.unref?.();
  };
  const timeout = setTimeout(stop, timeoutMs);
  timeout.unref?.();
  child.once('close', () => {
    closed = true;
    clearTimeout(timeout);
    signal.removeEventListener('abort', stop);
    // A wrapper can close its pipes before the rest of its group has stopped.
    if (killTimer && GROUPED && child.pid && groupAlive()) { killTimer.ref?.(); return; }
    clearTimeout(killTimer);
    finish();
  });
  if (signal.aborted) stop();
  else signal.addEventListener('abort', stop, { once: true });
  return { stop, done, get stopped() { return stopped; } };
}

/** A CLI's executable; npm's Windows shim runs through its JS entry, never a shell. */
function hostCommand(name, label, shimEntry) {
  if (isAbsolute(name) || name.includes('/') || name.includes('\\')) {
    try {
      if (!statSync(name).isFile()) throw new Error('not a file');
      accessSync(name, process.platform === 'win32' ? constants.F_OK : constants.X_OK);
      const target = realpathSync(name);
      return /\.[cm]?js$/.test(target) ? [process.execPath, target] : [name];
    } catch {
      throw new AgentError('not-installed', `${label} is not executable at the configured path`);
    }
  }
  const names = process.platform === 'win32' ? [`${name}.exe`, ...(shimEntry ? [`${name}.cmd`] : [])] : [name];
  const localBin = join(homedir(), '.local', 'bin');
  const directories = [...(process.env.PATH ?? '').split(delimiter).filter(Boolean), localBin];
  for (const directory of [...new Set(directories)]) {
    for (const file of names.map(each => join(directory, each))) {
      try {
        if (!statSync(file).isFile()) continue;
        accessSync(file, process.platform === 'win32' ? constants.F_OK : constants.X_OK);
        if (file.endsWith('.cmd')) {
          const entry = join(directory, ...shimEntry);
          if (existsSync(entry)) return [process.execPath, entry];
          continue;
        }
        const target = realpathSync(file);
        return /\.[cm]?js$/.test(target) ? [process.execPath, target] : [file];
      } catch { /* Another PATH entry may contain the executable. */ }
    }
  }
  throw new AgentError('not-installed', `install ${label} on this host before signing in`);
}

/** `bundledClaude()`: the runtime an installed Claude SDK carries, for a host with no `claude` of its own. */
function commandOf(backend, bundledClaude) {
  if (backend === 'codex') return hostCommand('codex', 'Codex', ['node_modules', '@openai', 'codex', 'bin', 'codex.js']);
  if (backend === 'acp:agy') return hostCommand('agy', 'agy');
  if (backend === 'acp:kiro') return hostCommand('kiro-cli', 'Kiro CLI');
  if (backend === 'acp:perch') return hostCommand('perch', 'Perch', ['node_modules', 'perchai-cli', 'bin', 'perch']);
  if (backend === 'acp:devin') return hostCommand('devin', 'Devin', ['node_modules', 'devin', 'bin', 'devin.js']);
  if (backend === 'acp:pi') {
    const override = process.env.PI_ACP_PI_COMMAND?.trim();
    return override
      ? hostCommand(override, 'pi')
      : hostCommand('pi', 'pi', ['node_modules', '@earendil-works', 'pi-coding-agent', 'dist', 'bundle', 'cli.js']);
  }
  try {
    return hostCommand('claude', 'Claude Code', ['node_modules', '@anthropic-ai', 'claude-code', 'cli.js']);
  } catch (error) {
    const file = bundledClaude?.();
    if (file) return [file];
    throw error;
  }
}

/** Whether an agent other than DSH is on this host, from what is on disk. */
export function anyAgentInstalled(dataRoot) {
  for (const { command, label } of TERMINAL_ACP) {
    try {
      hostCommand(command, label, command === 'perch' ? ['node_modules', 'perchai-cli', 'bin', 'perch'] : undefined);
      return true;
    } catch { /* Not on this host. */ }
  }
  for (const [command, label] of [['qwen', 'Qwen Code'], ['opencode', 'OpenCode']]) {
    try {
      hostCommand(command, label);
      return true;
    } catch { /* Not on this host. */ }
  }
  try {
    commandOf('acp:pi', () => bundledClaude(dataRoot));
    let rpc = false;
    try { rpc = JSON.parse(readFileSync(join(dataRoot, 'session-settings.json'), 'utf8'))?.piTransport === 'rpc'; }
    catch { /* the default remains ACP */ }
    if (!rpc) hostCommand('pi-acp', 'pi-acp');
    return true;
  } catch { /* Pi needs both its CLI and ACP adapter. */ }
  return ['codex', 'acp:agy', 'claude'].some(backend => {
    try { return Boolean(commandOf(backend, () => bundledClaude(dataRoot))); } catch { return false; }
  });
}

function statusMeansSignedOut(backend, output) {
  if (backend === 'codex') return output === 'Not logged in';
  if (backend === 'acp:agy') {
    return output === '' || /^(?:Not logged in|Not signed in|Please (?:run )?agy login)\b/i.test(output);
  }
  if (backend === 'claude') {
    try {
      return JSON.parse(output)?.loggedIn === false;
    } catch {
      return /^(?:Not logged in|Not signed in)\b/i.test(output);
    }
  }
  return false;
}

/** Runs a sign-in check; `job` holds its process so a cancel can stop it. */
async function checkStatus(backend, [file, ...args], signal, job) {
  // `login status` leaves out keys in the environment, which Codex uses too.
  if (backend === 'codex' && ['OPENAI_API_KEY', 'CODEX_API_KEY'].some(name => process.env[name]?.trim())) return 'ok';
  if (backend === 'acp:kiro') {
    const controller = new AbortController();
    const onAbort = () => controller.abort();
    if (signal.aborted) controller.abort();
    else signal.addEventListener('abort', onAbort, { once: true });
    if (job) job.stop = () => controller.abort();
    try {
      const result = await probeKiroOauth(file, { timeoutMs: 5000, signal: controller.signal, prefixArgs: args });
      return result.status;
    } finally {
      signal.removeEventListener('abort', onAbort);
      if (job) delete job.stop;
    }
  }
  const argv = backend === 'codex' ? ['login', 'status']
    : backend === 'claude' ? ['auth', 'status']
    : backend === 'acp:perch' ? ['status']
    : backend === 'acp:devin' ? ['auth', 'status']
    : ['login', '--status'];
  const env = backend === 'acp:perch' || backend === 'acp:devin'
    ? { ...process.env, ...FAIL_CLOSED_PROXY_ENV }
    : process.env;
  return new Promise(resolve => {
    const child = spawn(file, [...args, ...argv], { env, detached: GROUPED, stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true });
    const stopping = stopOnAbort(child, signal, 10_000);
    if (job) { job.child = child; job.stop = stopping.stop; }
    let stdout = '', stderr = '', failed = false;
    for (const [name, stream] of [['stdout', child.stdout], ['stderr', child.stderr]]) {
      let bytes = 0;
      stream.setEncoding('utf8').on('data', text => {
        bytes += Buffer.byteLength(text);
        if (bytes > MAX_OUTPUT) { stopping.stop(); return; }
        if (name === 'stdout') stdout += text; else stderr += text;
      });
    }
    child.on('error', () => { failed = true; });
    child.once('close', async code => {
      await stopping.done;
      if (job) { delete job.child; delete job.stop; }
      let auth = 'unknown';
      const output = stripVTControlCharacters(`${stdout}${stderr}`).trim();
      if (!failed && !stopping.stopped) {
        if (backend === 'acp:perch') {
          if (code === 0 && /\bSigned in\b/i.test(output)) auth = 'ok';
          else if ((code === 1 || code === 2) && /\bNot signed in\b/i.test(output)) auth = 'missing';
        } else if (backend === 'acp:devin') {
          if (/^Not logged in\b/im.test(output)) auth = 'missing';
          else if (code === 0 && /^Logged in\b/im.test(output)) auth = 'ok';
        } else if (code === 0) auth = 'ok';
        // A non-zero exit only means signed out when the CLI says so explicitly.
        else if (code === 1 && statusMeansSignedOut(backend, output)) auth = 'missing';
      }
      resolve(auth);
    });
  });
}

function parseSafeHttpsUrl(raw) {
  if (typeof raw !== 'string' || !raw.startsWith('https://') || !URL.canParse(raw)) return undefined;
  const url = new URL(raw);
  if (url.username || url.password || url.port) return undefined;
  if (url.hostname.split('.').some(label => !label || label.startsWith('xn--'))) return undefined;
  return url;
}

function parseLoopbackUrl(raw, expectedPath) {
  if (typeof raw !== 'string' || !raw.startsWith('http://') || !URL.canParse(raw)) return undefined;
  const url = new URL(raw);
  if (url.username || url.password) return undefined;
  if (url.hostname !== 'localhost' && url.hostname !== '127.0.0.1') return undefined;
  const port = Number(url.port);
  if (!Number.isInteger(port) || port < 1 || port > 65535) return undefined;
  if (expectedPath !== undefined && url.pathname !== expectedPath) return undefined;
  return { port, url };
}

/** The link and code from Kiro's device-flow prompt, once both lines are complete. */
function kiroDeviceChallenge(output) {
  const text = stripVTControlCharacters(output);
  const code = /(?:^|\r?\n)[ \t]*Code:[ \t]+(\S+)[ \t]*\r?\n/.exec(text)?.[1];
  const url = /(?:^|\r?\n)[ \t]*Open this URL:[ \t]+(\S+)[ \t]*\r?\n/.exec(text)?.[1];
  if (url === undefined || code === undefined) return undefined;
  if (!/^[A-Za-z0-9-]{4,128}$/.test(code)) return null;
  const parsed = parseSafeHttpsUrl(url);
  if (!parsed) return null;
  const host = parsed.hostname.toLowerCase();
  const path = parsed.pathname;
  const awsApps = (host === 'view.awsapps.com' || /^[a-z0-9-]+\.awsapps\.com$/.test(host)) &&
    (path === '/start' || path.startsWith('/start/'));
  const ssoDevice = /^device\.sso\.[a-z0-9-]+\.amazonaws\.com$/.test(host);
  return awsApps || ssoDevice ? { url, code } : null;
}

/** Validates Kiro's browser sign-in URL captured via the private browser shim. */
function parseKiroPortalUrl(raw) {
  const url = raw.trim().split(/\r?\n/, 1)[0]?.trim();
  const parsed = parseSafeHttpsUrl(url);
  if (!parsed || parsed.hostname.toLowerCase() !== 'app.kiro.dev' || parsed.pathname !== '/signin') return null;
  const loopback = parseLoopbackUrl(parsed.searchParams.get('redirect_uri') ?? '');
  if (!loopback) return null;
  return {
    challenge: { url, input: 'code' },
    callbackTarget: { port: loopback.port, path: '/oauth/callback', mode: 'kiro-portal' },
  };
}

/** Extracts Perch's OAuth start URL (ignoring the intro line's app root URL). */
function perchChallenge(output) {
  const text = stripVTControlCharacters(output);
  const url = /(?:sign in here|to sign in):\r?\n[ \t]*(https?:\/\/\S+)[ \t]*\r?\n/i.exec(text)?.[1];
  if (url === undefined) return undefined;
  const parsed = parseSafeHttpsUrl(url);
  if (!parsed || parsed.hostname.toLowerCase() !== 'app.perchai.app' ||
      parsed.pathname !== '/api/perch-terminal/cli-auth/start') return null;
  const loopback = parseLoopbackUrl(parsed.searchParams.get('redirect_to') ?? '', '/callback');
  if (!loopback) return null;
  return {
    challenge: { url, input: 'code' },
    callbackTarget: { port: loopback.port, path: '/callback', mode: 'perch' },
  };
}

/** Extracts Devin's manual-token sign-in URL after stripping OSC-8 hyperlinks. */
function devinChallenge(output) {
  const text = stripVTControlCharacters(output);
  const url = /\bVisit[ \t]+(https?:\/\/\S+)(?=[ \t\r\n])/i.exec(text)?.[1];
  if (url === undefined) return undefined;
  const parsed = parseSafeHttpsUrl(url);
  if (!parsed || parsed.hostname.toLowerCase() !== 'app.devin.ai' ||
      parsed.pathname !== '/auth/cli/continue') return null;
  return { url, input: 'code' };
}

function parseKiroCallbackInput(raw) {
  const cleaned = raw.trim().replace(/^<|>$/g, '').replace(/^["']|["']$/g, '');
  const code = /^(?:localhost|127\.0\.0\.1):\d+\//.test(cleaned) ? `http://${cleaned}` : cleaned;
  if (!code.startsWith('http://') || !URL.canParse(code)) return undefined;
  const url = new URL(code);
  if (url.username || url.password) return undefined;
  if (url.hostname !== 'localhost' && url.hostname !== '127.0.0.1') return undefined;
  if (url.pathname !== '/oauth/callback' && url.pathname !== '/oauth/callback/') return undefined;
  const authCode = url.searchParams.get('code')?.trim();
  if (!authCode) return undefined;
  return { search: url.search, code: authCode };
}

function parsePerchCallbackInput(raw) {
  const cleaned = raw.trim().replace(/^<|>$/g, '').replace(/^["']|["']$/g, '');
  if (/^[A-Za-z0-9._-]{20,512}$/.test(cleaned)) return cleaned;
  const candidate = /^(?:localhost|127\.0\.0\.1):\d+\//.test(cleaned) ? `http://${cleaned}` : cleaned;
  if (!candidate.startsWith('http://') || !URL.canParse(candidate)) return undefined;
  const url = new URL(candidate);
  if (url.username || url.password) return undefined;
  if (url.hostname !== 'localhost' && url.hostname !== '127.0.0.1') return undefined;
  if (url.pathname !== '/callback' && url.pathname !== '/callback/') return undefined;
  const authCode = url.searchParams.get('code')?.trim();
  return authCode && /^[A-Za-z0-9._-]{20,512}$/.test(authCode) ? authCode : undefined;
}

function deliverLoopbackCallback(port, path, timeoutMs = 10_000) {
  return new Promise(resolve => {
    const req = http.get({ hostname: '127.0.0.1', port, path, timeout: timeoutMs }, res => {
      res.resume();
      res.once('end', () => resolve({ status: res.statusCode ?? 0 }));
      res.once('error', error => resolve({ error }));
    });
    req.once('timeout', () => { req.destroy(new Error('loopback callback timed out')); });
    req.once('error', error => resolve({ error }));
  });
}

/** The link and code from Codex's device prompt, once both lines are complete. */
function deviceChallenge(output) {
  const text = stripVTControlCharacters(output);
  const url = /Open this link in your browser[^\n]*\n[ \t]+(\S+)[ \t]*\r?\n/.exec(text)?.[1];
  const code = /Enter this one-time code[^\n]*\n[ \t]+(\S+)[ \t]*\r?\n/.exec(text)?.[1];
  if (url === undefined || code === undefined) return undefined;
  // Only the official device page is ever shown to the user.
  return url === DEVICE_URL && /^[A-Za-z0-9-]{1,128}$/.test(code) ? { url, code } : null;
}

/** A paste-code CLI's first complete link, which must be one of its vendor's own sign-in pages. */
const linkChallenge = hosts => output => {
  const url = /(https?:\/\/\S+)[ \t]*\r?\n/.exec(stripVTControlCharacters(output))?.[1];
  if (url === undefined) return undefined;
  return url.startsWith('https://') && URL.canParse(url) && hosts.includes(new URL(url).hostname) ? { url, input: 'code' } : null;
};

const FLOWS = {
  codex: { args: ['login', '--device-auth'], stdin: 'ignore', challenge: deviceChallenge },
  claude: { args: ['auth', 'login'], stdin: 'pipe', challenge: linkChallenge(SIGN_IN_HOSTS.claude) },
  'acp:agy': { args: ['login', '--no-browser'], stdin: 'pipe', challenge: linkChallenge(SIGN_IN_HOSTS['acp:agy']) },
  'acp:kiro': { args: ['login', '--use-device-flow', '--license', 'free'], stdin: 'ignore', challenge: kiroDeviceChallenge },
};

/** What the CLI reads back: the code (for agy also the whole callback URL), one printable line. */
function pastedCode(value) {
  const code = typeof value === 'string' ? value.trim() : '';
  if (!/^[\x20-\x7e]+$/.test(code) || code.length >= 4096) {
    throw new AgentError('bad-request', 'code must be one printable line under 4 KB');
  }
  return code;
}

/** Lines a pi-auth.js process writes, each to `read` as an object. */
function readLines(stream, read) {
  let rest = '';
  stream.setEncoding('utf8').on('data', text => {
    const lines = (rest + text).split('\n');
    rest = lines.pop().slice(-PI_LINE_MAX);
    for (const line of lines) {
      try { read(JSON.parse(line)); } catch { /* Not one of the helper's lines. */ }
    }
  });
}

/** pi's providers as the App lists them, from the helper's `list` line. */
function piProviders(line) {
  const rows = Array.isArray(line?.providers) && line.providers.every(row => typeof row?.id === 'string') ? line.providers : undefined;
  if (rows === undefined) return { auth: 'unknown', providers: [] };
  // A hub-owned endpoint makes pi usable, but the API key list shows it.
  return { auth: rows.some(row => row.state === 'ready') ? 'ready' : 'missing', providers: rows.filter(row => !row.id.startsWith(PI_OWNED)) };
}

const httpsUrl = url => (typeof url === 'string' && url.startsWith('https://') && URL.canParse(url) ? url : undefined);
const plain = text => (typeof text === 'string' ? stripVTControlCharacters(text) : undefined);

/** What the App shows for one of pi's prompts; `manual_code` asks for a pasted code or redirect URL. */
const piPrompt = ({ type, message, placeholder, options }) => ({
  type: type === 'manual_code' ? 'code' : type, message: plain(message),
  ...(placeholder ? { placeholder: plain(placeholder) } : {}),
  ...(type === 'select' ? { options: options.map(({ id, label, description }) => ({ id, label: plain(label), ...(description ? { description: plain(description) } : {}) })) } : {}),
});

/** A sign-in event: the page to open, a device code, or the provider's latest words. */
function piEvent(job, event) {
  if (event.type === 'auth_url' || event.type === 'device_code') {
    const url = httpsUrl(event.type === 'auth_url' ? event.url : event.verificationUri);
    job.challenge = { ...(url ? { url } : {}), ...(event.type === 'device_code' ? { code: plain(event.userCode) } : {}) };
    if (job.challenge.code) job.secrets.push(job.challenge.code);
    job.message = plain(event.instructions);
  } else job.message = plain(event.message);
}

const redact = (job, text) => job.secrets.reduce((result, secret) => result.replaceAll(secret, '[redacted]'), text);

const piView = (list, job) => ({
  ...PI, ...list,
  ...(job ? {
    loginId: job.id, provider: job.provider, state: job.state, ...job.challenge,
    ...(job.message ? { message: job.message } : {}),
    ...(job.prompt ? { prompt: piPrompt(job.prompt) } : {}),
    ...(job.error ? { error: job.error } : {}),
  } : {}),
});

const view = job => ({
  ...viewOf(job.backend),
  ...(job.method ? { method: job.method } : {}),
  ...(job.command ? { command: job.command } : {}),
  ...(job.provider ? { provider: job.provider } : {}),
  loginId: job.id,
  state: job.state,
  ...job.challenge,
  ...(job.error ? { error: job.error } : {}),
  ...(job.tail ? { tail: job.tail } : {}),
});
const unfinished = job => job?.state === 'starting' || job?.state === 'waiting';

export class AgentLogin {
  #jobs = new Map(); // backend -> its latest login
  #checks = new Set();
  #piList; // pi's latest providers, for views between two listings
  #piAsksMore = new Set(); // providers whose key login asked for more than the key
  #onComplete;
  #bundledClaude;
  #stop = new AbortController();

  constructor({ onComplete, bundledClaude } = {}) {
    this.#onComplete = onComplete;
    this.#bundledClaude = bundledClaude;
  }

  active(backend) { return unfinished(this.#jobs.get(backend)); }

  /** Whether the CLI is on this host, found without running it. */
  installed(backend) {
    try { return Boolean(commandOf(backend, this.#bundledClaude)); } catch { return false; }
  }

  /** Status view for Kiro sharing Hub's cached whoami probe without launching a CLI when absent. */
  kiroStatusView(auth, installed) {
    if (installed ?? this.installed('acp:kiro')) return { ...viewOf('acp:kiro'), auth };
    return { backend: 'acp:kiro', method: 'device-code', command: KIRO_DEVICE_COMMAND, login: false, auth: 'unknown' };
  }

  async auth(backend, action, loginId, force = false, code = undefined, provider = undefined, type = undefined) {
    if (!SUPPORTED_BACKENDS.has(backend)) throw new AgentError('unsupported', 'this backend has no host login');
    if (backend === 'acp:pi') return this.#pi(action, loginId, code, provider, type);
    if (action === 'logout') throw new AgentError('unsupported', 'this backend signs out in its own CLI');
    if (loginId !== undefined || action === 'cancel' || action === 'submit') {
      const job = this.#jobs.get(backend);
      if (job === undefined || job.id !== loginId) throw new AgentError('auth-flow-not-found', 'this login is no longer current');
      if (action === 'submit') return this.#submit(job, code);
      if (action === 'cancel' && unfinished(job)) {
        job.cancelled = true;
        job.stop?.();
        await job.checking;
        await job.done;
      }
      return view(job);
    }
    const current = this.#jobs.get(backend);
    if (action === 'status') {
      let auth = 'unknown';
      if (!unfinished(current)) {
        const check = checkStatus(backend, commandOf(backend, this.#bundledClaude), this.#stop.signal);
        this.#checks.add(check);
        auth = await check;
        this.#checks.delete(check);
      }
      // A login may start while a standalone status check is still running.
      const active = this.#jobs.get(backend);
      return unfinished(active) ? { ...view(active), auth: 'unknown' } : { ...viewOf(backend), auth };
    }
    let chosenProvider;
    if (backend === 'acp:kiro') {
      if (provider !== undefined && provider !== 'device' && provider !== 'portal') {
        throw new AgentError('bad-request', 'provider must be device or portal');
      }
      chosenProvider = provider ?? 'device';
      if (chosenProvider === 'portal' && process.platform !== 'linux') {
        throw new AgentError('unsupported', 'Kiro browser sign-in is only supported on Linux; use device-code instead');
      }
    } else if (backend === 'acp:perch') {
      if (provider !== undefined && provider !== 'google' && provider !== 'github') {
        throw new AgentError('bad-request', 'provider must be google or github');
      }
      chosenProvider = provider ?? 'google';
    }
    const python3 = backend === 'acp:devin' ? findPython3() : undefined;
    if (backend === 'acp:devin' && !python3) {
      throw new AgentError('auth-interactive-required', 'Devin sign-in requires a terminal on this host');
    }
    const command = commandOf(backend, this.#bundledClaude);
    if (unfinished(current)) throw new AgentError('auth-busy', `${backend} is already signing in`);
    const job = { id: randomUUID(), backend, state: 'starting', ...(chosenProvider ? { provider: chosenProvider } : {}) };
    if (backend === 'acp:kiro') {
      job.method = chosenProvider === 'portal' ? 'paste-code' : 'device-code';
      job.command = chosenProvider === 'portal' ? KIRO_PORTAL_COMMAND : KIRO_DEVICE_COMMAND;
    }
    this.#jobs.set(backend, job);
    if (backend === 'acp:perch') {
      this.#startPerch(job, command, chosenProvider);
      await Promise.race([job.prompted, job.done]);
      return view(job);
    }
    if (backend === 'acp:devin') {
      this.#startDevin(job, command, python3);
      await Promise.race([job.prompted, job.done]);
      return view(job);
    }
    if (FLOWS[backend].stdin === 'pipe') {
      // The link is printed at once: answer with it rather than have the App poll for it.
      this.#start(job, command);
      await Promise.race([job.prompted, job.done]);
      return view(job);
    }
    // A device login (or Kiro sign-in) drops the current sign-in first.
    job.checking = checkStatus(backend, command, this.#stop.signal, job);
    const auth = await job.checking;
    if (this.#stop.signal.aborted) throw new AgentError('disposed', 'agent login is closed');
    if (job.cancelled) { job.state = 'cancelled'; return view(job); }
    if (auth === 'ok') {
      if (!force) {
        this.#jobs.delete(backend);
        const label = backend === 'acp:kiro' ? 'Kiro CLI' : 'Codex';
        throw new AgentError('auth-already-signed-in', `${label} is already signed in on this host`);
      }
      job.checking = this.#logout(job, command);
      const result = await job.checking;
      // The old account is gone even if the replacement login is cancelled.
      if (result.code === 0) this.#onComplete?.(backend);
      if (this.#stop.signal.aborted) throw new AgentError('disposed', 'agent login is closed');
      if (job.cancelled) { job.state = 'cancelled'; return view(job); }
      if (result.code !== 0) {
        job.state = 'failed';
        job.error = 'auth-command-failed';
        job.tail = result.tail;
        return view(job);
      }
    }
    if (backend === 'acp:kiro' && chosenProvider === 'portal') {
      this.#startKiroPortal(job, command);
      let startupTimer;
      const timedOut = new Promise(resolve => {
        startupTimer = setTimeout(() => resolve('timeout'), KIRO_PORTAL_START_TIMEOUT_MS);
        startupTimer.unref?.();
      });
      const outcome = await Promise.race([job.prompted, job.done, timedOut]);
      clearTimeout(startupTimer);
      if (outcome === 'timeout' && job.state === 'starting') {
        job.state = 'failed';
        job.error = 'auth-start-timeout';
        job.stop?.();
        await job.done;
      }
      return view(job);
    }
    this.#start(job, command);
    return view(job);
  }

  /** Hands the CLI the pasted code (or delivers a validated loopback callback) once, then reports how its login ended. */
  async #submit(job, value) {
    if (job.challenge?.input !== 'code' && !job.callbackTarget && FLOWS[job.backend]?.stdin !== 'pipe') {
      throw new AgentError('unsupported', 'this login takes no code');
    }
    const code = pastedCode(value);
    if (job.state !== 'waiting') return view(job);
    if (job.callbackTarget) {
      let path, secrets;
      if (job.callbackTarget.mode === 'kiro-portal') {
        const parsed = parseKiroCallbackInput(code);
        if (!parsed) throw new AgentError('bad-request', 'paste the full localhost callback URL from your browser');
        path = `/oauth/callback${parsed.search}`;
        secrets = [code, parsed.code];
      } else {
        const extracted = parsePerchCallbackInput(code);
        if (!extracted) throw new AgentError('bad-request', 'paste the callback URL or authorization code from your browser');
        path = `/callback?code=${encodeURIComponent(extracted)}`;
        secrets = [code, extracted];
      }
      if (!job.submitted) {
        job.submitted = true;
        job.secrets = [...(job.secrets ?? []), ...secrets.filter(Boolean)];
        await deliverLoopbackCallback(job.callbackTarget.port, path);
      }
      await job.done;
      return view(job);
    }
    // A second submit waits for the first code's answer.
    if (!job.submitted) {
      job.submitted = true;
      // The CLI may repeat a rejected code in its error; the tail never carries it.
      let param = null;
      try { param = new URL(code).searchParams.get('code'); } catch { /* A bare code. */ }
      job.secrets = [code, param].filter(Boolean);
      job.child.stdin.end(`${code}\n`);
    }
    await job.done;
    return view(job);
  }

  #logout(job, [file, ...args]) {
    const logoutArgs = job.backend === 'acp:devin' ? ['auth', 'logout'] : ['logout'];
    const child = spawn(file, [...args, ...logoutArgs], { detached: GROUPED, stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true });
    job.child = child;
    const stopping = stopOnAbort(child, this.#stop.signal, 10_000);
    job.stop = stopping.stop;
    let output = '';
    const read = text => { output = (output + text).slice(-MAX_OUTPUT); };
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding('utf8').on('data', read);
    return new Promise(resolve => {
      child.on('error', error => read(`\n${error.message}`));
      child.on('close', async code => {
        await stopping.done;
        delete job.child;
        delete job.stop;
        resolve({ code: stopping.stopped ? null : code, tail: outputTail(output) });
      });
    });
  }

  #start(job, [file, ...args]) {
    const flow = FLOWS[job.backend];
    const env = job.backend === 'acp:kiro'
      ? { ...process.env, NO_COLOR: '1', KIRO_LOG_NO_COLOR: '1' }
      : process.env;
    this.#runProcess(job, file, [...args, ...flow.args], { stdin: flow.stdin, env, challenge: flow.challenge });
  }

  #startKiroPortal(job, [file, ...args]) {
    const shimDir = mkdtempSync(join(tmpdir(), 'dsh-kiro-login-'));
    const urlFile = join(shimDir, 'url');
    const shimScript = '#!/bin/sh\nif [ -n "$DSH_LOGIN_URL_FILE" ]; then\n  printf \'%s\\n\' "$1" > "$DSH_LOGIN_URL_FILE.tmp" && PATH="${PATH:+$PATH:}/usr/bin:/bin" mv "$DSH_LOGIN_URL_FILE.tmp" "$DSH_LOGIN_URL_FILE"\nfi\n';
    for (const name of ['xdg-open', 'sensible-browser', 'x-www-browser']) {
      writeFileSync(join(shimDir, name), shimScript, { mode: 0o700 });
    }
    const env = {
      ...process.env,
      NO_COLOR: '1',
      KIRO_LOG_NO_COLOR: '1',
      BROWSER: join(shimDir, 'xdg-open'),
      DSH_LOGIN_URL_FILE: urlFile,
      PATH: `${shimDir}${delimiter}${process.env.PATH ?? ''}`,
    };
    this.#runProcess(job, file, [...args, 'login', '--license', 'free'], {
      stdin: 'ignore', env, shimDir, urlFile, parseUrl: parseKiroPortalUrl,
    });
  }

  #startPerch(job, [file, ...args], provider) {
    const env = { ...process.env, SSH_CONNECTION: '1', PERCH_NO_UPDATE_NOTIFIER: '1', NO_COLOR: '1' };
    this.#runProcess(job, file, [...args, 'login', provider], {
      stdin: 'ignore', env, challenge: perchChallenge,
    });
  }

  #startDevin(job, [file, ...args], python3) {
    const env = { ...process.env, NO_COLOR: '1', BROWSER: 'false', TERM: 'xterm-256color' };
    delete env.DISPLAY;
    delete env.WAYLAND_DISPLAY;
    this.#runProcess(job, python3, ['-u', '-c', PTY_HELPER_PY, file, ...args, 'auth', 'login', '--force-manual-token-flow'], {
      stdin: 'pipe', env, challenge: devinChallenge,
    });
  }

  #runProcess(job, file, argv, { stdin, env, challenge, shimDir, urlFile, parseUrl }) {
    const child = spawn(file, argv, { env, detached: GROUPED, stdio: [stdin, 'pipe', 'pipe'], windowsHide: true });
    job.child = child;
    const stopping = stopOnAbort(child, this.#stop.signal, LOGIN_TIMEOUT_MS);
    job.stop = stopping.stop;
    // A code written after the CLI has exited fails here; its exit reports the login.
    child.stdin?.on('error', () => {});
    let output = '';
    let prompted;
    job.prompted = new Promise(resolve => { prompted = resolve; });
    const applyFound = found => {
      if (job.state !== 'starting') return;
      if (found === null) {
        job.error = 'auth-output-unsupported';
        job.stop();
      } else if (found) {
        if (found.challenge) {
          job.challenge = found.challenge;
          job.callbackTarget = found.callbackTarget;
        } else {
          job.challenge = found;
        }
        if (job.challenge.code) job.secrets = [job.challenge.code];
        job.state = 'waiting';
        prompted();
      }
    };
    let pollTimer;
    if (urlFile && parseUrl) {
      pollTimer = setInterval(() => {
        if (job.state !== 'starting') { clearInterval(pollTimer); pollTimer = undefined; return; }
        let raw;
        try { raw = readFileSync(urlFile, 'utf8'); } catch { return; }
        if (!raw.trim()) return;
        clearInterval(pollTimer);
        pollTimer = undefined;
        applyFound(parseUrl(raw));
      }, 50);
      pollTimer.unref?.();
    }
    const read = text => {
      output = (output + text).slice(-MAX_OUTPUT);
      if (challenge && job.state === 'starting') applyFound(challenge(output));
    };
    for (const stream of [child.stdout, child.stderr]) stream.setEncoding('utf8').on('data', read);
    job.done = new Promise(resolve => {
      child.on('error', error => { job.error ??= 'auth-command-failed'; output = `${output}\n${error.message}`.slice(-MAX_OUTPUT); });
      child.once('close', async (exitCode, signal) => {
        if (pollTimer) { clearInterval(pollTimer); pollTimer = undefined; }
        await stopping.done;
        if (shimDir) {
          try { rmSync(shimDir, { recursive: true, force: true }); } catch { /* Best effort temp dir cleanup. */ }
        }
        delete job.child;
        delete job.stop;
        delete job.challenge;
        delete job.callbackTarget;
        job.state = job.cancelled ? 'cancelled'
          : stopping.stopped ? (job.error ? 'failed' : 'timed-out')
          : exitCode === 0 ? 'completed'
          : signal && !job.error ? 'timed-out'
          : 'failed';
        if (job.state === 'failed') {
          job.error ??= 'auth-command-failed';
          job.tail = outputTail(job.secrets?.reduce((text, secret) => text.replaceAll(secret, '[redacted]'), output) ?? output);
        }
        delete job.secrets;
        if (job.state === 'completed') this.#onComplete?.(job.backend);
        resolve();
      });
    });
  }

  /** pi's sign-in: every view carries its providers; a login also its current step. */
  async #pi(action, loginId, code, provider, type) {
    const entry = commandOf('acp:pi').at(-1);
    if (loginId !== undefined || action === 'submit' || action === 'cancel') {
      const job = this.#jobs.get('acp:pi');
      if (job === undefined || job.id !== loginId) throw new AgentError('auth-flow-not-found', 'this login is no longer current');
      if (action === 'submit') await this.#piAnswer(job, code);
      if (action === 'cancel' && job.state === 'waiting') await this.#piCancel(job);
      return piView(this.#piList ??= await this.#piListing(entry), job);
    }
    if (action === 'status') {
      this.#piList = await this.#piListing(entry);
      // A reopened panel finds the login still running.
      const running = this.#jobs.get('acp:pi');
      return piView(this.#piList, unfinished(running) ? running : undefined);
    }
    if (!provider) throw new AgentError('bad-request', 'provider is required');
    if (action === 'logout') {
      const line = await this.#piRun(entry, ['logout', provider]);
      if (line.done) this.#onComplete?.('acp:pi');
      this.#piList = await this.#piListing(entry);
      if (!line.done) throw new AgentError('auth-command-failed', cleanAgentDiagnostic(String(line.error ?? 'pi did not sign out')));
      return piView(this.#piList);
    }
    if (unfinished(this.#jobs.get('acp:pi'))) throw new AgentError('auth-busy', 'acp:pi is already signing in');
    this.#piList = await this.#piListing(entry);
    if (this.#piList.auth === 'unknown') throw new AgentError('auth-command-failed', 'pi\'s SDK could not be loaded on this host');
    const offered = this.#piList.providers.find(row => row.id === provider);
    if (offered === undefined) throw new AgentError('unknown-provider', `pi has no sign-in for ${provider}`);
    const method = type ?? (offered.signIn ? 'oauth' : 'api_key');
    if (!(method === 'oauth' ? offered.signIn : offered.apiKey)) throw new AgentError('bad-request', `${provider} has no ${method} login`);
    // Another request may have started a login while the list was read.
    if (unfinished(this.#jobs.get('acp:pi'))) throw new AgentError('auth-busy', 'acp:pi is already signing in');
    const job = this.#piStart(entry, provider, method);
    await Promise.race([job.step, job.done]);
    return piView(this.#piList, job);
  }

  async #piCancel(job) {
    job.cancelled = true;
    // The helper cancels pi's login when its input ends; a flow deaf to that is stopped.
    job.child.stdin.end();
    const deaf = setTimeout(job.stop, STOP_GRACE_MS * 5);
    await job.done;
    clearTimeout(deaf);
  }

  /** The providers pi signs in to with a key alone, as far as this host knows; undefined when it cannot tell. */
  async piKeyProviders() {
    let entry;
    try { entry = commandOf('acp:pi').at(-1); } catch { return undefined; }
    this.#piList ??= await this.#piListing(entry);
    if (this.#piList.auth === 'unknown') return undefined;
    return new Set(this.#piList.providers.filter(row => row.apiKey && !this.#piAsksMore.has(row.id)).map(row => row.id));
  }

  /**
   * pi's own API key login for `provider`, answered with `key`: false, and
   * nothing stored, when the provider asks for more than the key.
   */
  async piApiKey(provider, key) {
    const entry = commandOf('acp:pi').at(-1);
    if (unfinished(this.#jobs.get('acp:pi'))) throw new AgentError('auth-busy', 'acp:pi is already signing in');
    const job = this.#piStart(entry, provider, 'api_key');
    await Promise.race([job.step, job.done]);
    if (job.prompt?.type === 'secret') await this.#piAnswer(job, key);
    if (job.state === 'waiting') {
      await this.#piCancel(job);
      this.#piAsksMore.add(provider);
      return false;
    }
    if (job.state === 'failed') throw new AgentError('auth-command-failed', job.error);
    return true;
  }

  /** Answers the current prompt, then waits for the next step or the end. */
  async #piAnswer(job, value) {
    if (job.state !== 'waiting') return;
    if (typeof value !== 'string' || value.length > 16 * 1024) throw new AgentError('bad-request', 'code must be a string under 16 KB');
    const prompt = job.prompt;
    if (prompt === undefined) throw new AgentError('bad-request', 'this login is not asking for anything now');
    if (prompt.type === 'select') {
      if (!prompt.options.some(option => option.id === value)) throw new AgentError('bad-request', 'code must be one of the prompt\'s option ids');
    } else if (value) {
      // pi may repeat a rejected key or code in its error; a pasted redirect URL carries the code.
      let param = null;
      try { param = new URL(value).searchParams.get('code'); } catch { /* A bare code or key. */ }
      job.secrets.push(...[value, value.trim(), param].filter(Boolean));
    }
    delete job.prompt;
    job.next();
    job.child.stdin.write(`${JSON.stringify({ answer: prompt.id, value })}\n`);
    await Promise.race([job.step, job.done]);
  }

  #piStart(entry, provider, type) {
    const job = { id: randomUUID(), backend: 'acp:pi', provider, state: 'waiting', secrets: [] };
    this.#jobs.set('acp:pi', job);
    const child = spawn(process.execPath, [PI_HELPER, entry, 'login', provider, type],
      { detached: GROUPED, stdio: ['pipe', 'pipe', 'pipe'], windowsHide: true });
    job.child = child;
    const stopping = stopOnAbort(child, this.#stop.signal, LOGIN_TIMEOUT_MS);
    job.stop = stopping.stop;
    child.stdin.on('error', () => {});
    let stepped;
    job.next = () => { job.step = new Promise(resolve => { stepped = resolve; }); };
    job.next();
    let ended, stderr = '';
    readLines(child.stdout, line => {
      if (line.prompt) {
        job.prompt = line.prompt;
        stepped();
      } else if (line.step) stepped();
      else if (line.withdrawn !== undefined && line.withdrawn === job.prompt?.id) delete job.prompt;
      else if (line.event) piEvent(job, line.event);
      else if (line.done || line.error) ended = line;
    });
    child.stderr.setEncoding('utf8').on('data', text => { stderr = (stderr + text).slice(-MAX_OUTPUT); });
    child.on('error', error => { stderr += `\n${error.message}`; });
    job.done = new Promise(resolve => {
      child.once('close', async () => {
        await stopping.done;
        for (const key of ['child', 'stop', 'challenge', 'message', 'prompt']) delete job[key];
        job.state = job.cancelled ? 'cancelled' : ended?.done ? 'done' : 'failed';
        if (job.state === 'failed') {
          const reason = stopping.stopped ? 'the sign-in timed out' : String(ended?.error ?? outputTail(stderr).at(-1) ?? 'pi stopped signing in');
          job.error = cleanAgentDiagnostic(redact(job, reason));
        }
        delete job.secrets;
        if (job.state === 'done') {
          this.#onComplete?.('acp:pi');
          this.#piList = await this.#piListing(entry);
        }
        resolve();
      });
    });
    return job;
  }

  /** The helper's last line for a one-shot command. */
  #piRun(entry, args) {
    const run = new Promise(resolve => {
      const child = spawn(process.execPath, [PI_HELPER, entry, ...args],
        { detached: GROUPED, stdio: ['ignore', 'pipe', 'ignore'], windowsHide: true });
      const stopping = stopOnAbort(child, this.#stop.signal, PI_LIST_TIMEOUT_MS);
      let last = {};
      readLines(child.stdout, line => { last = line; });
      child.on('error', () => {});
      child.once('close', async () => {
        await stopping.done;
        resolve(last);
      });
    });
    this.#checks.add(run);
    return run.finally(() => this.#checks.delete(run));
  }

  async #piListing(entry) {
    return piProviders(await this.#piRun(entry, ['list']));
  }

  async dispose() {
    const jobs = [...this.#jobs.values()];
    for (const job of jobs) job.cancelled = true;
    this.#stop.abort();
    await Promise.all([
      ...this.#checks,
      ...jobs.map(async job => { await job.checking; await job.done; }),
    ]);
  }
}
