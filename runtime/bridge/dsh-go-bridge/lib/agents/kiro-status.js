// Kiro's official, read-only account probe. Raw identity output never leaves
// this module: callers receive only oauth status and a non-sensitive detail.
import { spawn } from 'node:child_process';
import { stripVTControlCharacters } from 'node:util';

const MAX_OUTPUT_BYTES = 16 * 1024;
const STOP_GRACE_MS = 250;
const GROUPED = process.platform !== 'win32';
const ACCOUNT_TYPES = new Set([
  'builderid', 'awsbuilderid', 'iamidentitycenter', 'social', 'google', 'github',
]);
const API_KEY_TYPES = new Set(['apikey', 'api_key', 'api-key']);
const IDENTITY_FIELDS = ['email', 'userId', 'userName', 'username', 'startUrl', 'region', 'profileArn'];
const nonEmpty = value => typeof value === 'string' && value.trim().length > 0;

/** Decode the first JSON object, ignoring Kiro's later plain-text Profile block. */
function firstJsonObject(text) {
  const source = stripVTControlCharacters(text).replace(/^\uFEFF/, '').trimStart();
  if (!source.startsWith('{')) return undefined;
  let depth = 0, quoted = false, escaped = false;
  for (let index = 0; index < source.length; index += 1) {
    const char = source[index];
    if (quoted) {
      if (escaped) escaped = false;
      else if (char === '\\') escaped = true;
      else if (char === '"') quoted = false;
    } else if (char === '"') quoted = true;
    else if (char === '{') depth += 1;
    else if (char === '}' && --depth === 0) {
      try { return JSON.parse(source.slice(0, index + 1)); }
      catch { return undefined; }
    }
  }
  return undefined;
}

/** Classify documented whoami payloads without retaining account identifiers. */
export function kiroOauthFromJson(output) {
  const record = firstJsonObject(output);
  if (!record || typeof record !== 'object' || Array.isArray(record)) return { status: 'unknown' };
  if (Object.hasOwn(record, 'account') && record.account === null) return { status: 'missing' };
  if (!nonEmpty(record.accountType)) return { status: 'unknown' };
  const type = record.accountType.trim().toLowerCase().replace(/[\s_-]/g, '');
  if (API_KEY_TYPES.has(record.accountType.trim().toLowerCase())) {
    return { status: 'missing', detail: 'api-key' };
  }
  if (!ACCOUNT_TYPES.has(type) || !IDENTITY_FIELDS.some(field => nonEmpty(record[field]))) {
    return { status: 'unknown' };
  }
  return { status: 'ok', detail: 'cli-whoami' };
}

/** Older CLIs lack --format; their plain output is accepted only with an identity line. */
export function kiroOauthFromText(output) {
  const lines = stripVTControlCharacters(output).replace(/^\uFEFF/, '').trim().split(/\r?\n/);
  const first = lines[0]?.trim() ?? '';
  if (/^Not logged in(?:[.!]?)$/i.test(first)) return { status: 'missing' };
  if (/^Authenticated with API key\b/i.test(first)) return { status: 'missing', detail: 'api-key' };
  if (/^Logged in with \S/i.test(first) && /^(?:Email|Profile):\s+\S/im.test(lines.slice(1).join('\n').trim())) {
    return { status: 'ok', detail: 'cli-whoami' };
  }
  return { status: 'unknown' };
}

function unsupportedJsonFormat(stdout, stderr) {
  const text = stripVTControlCharacters(`${stdout}\n${stderr}`);
  return /(?:unexpected|unknown|unrecognized|unsupported|invalid)[^\n]{0,80}--format\b/i.test(text) ||
    /--format\b[^\n]{0,80}(?:unexpected|unknown|unrecognized|unsupported|invalid)/i.test(text);
}

function stopGroup(child, stopped) {
  if (!child.pid || stopped.value) return;
  try {
    if (GROUPED) process.kill(-child.pid, 'SIGTERM');
    else child.kill('SIGTERM');
  } catch { /* The process may already have exited. */ }
  setTimeout(() => {
    try {
      if (GROUPED) process.kill(-child.pid, 'SIGKILL');
      else child.kill('SIGKILL');
    } catch { /* Already stopped. */ }
  }, STOP_GRACE_MS).unref?.();
  stopped.value = true;
}

function runWhoami(file, args, { env, cwd, timeoutMs, signal }) {
  return new Promise(resolve => {
    if (signal?.aborted || timeoutMs <= 0) return resolve({ failed: true });
    let child;
    try {
      child = spawn(file, args, {
        cwd, env, detached: GROUPED, stdio: ['ignore', 'pipe', 'pipe'], windowsHide: true,
      });
    } catch { resolve({ failed: true, stdout: '', stderr: '' }); return; }
    let stdout = '', stderr = '', bytes = 0, failed = false, settled = false;
    const stopped = { value: false };
    const finish = result => {
      if (settled) return;
      settled = true;
      clearTimeout(timer);
      signal?.removeEventListener('abort', abort);
      resolve({ failed, stdout, stderr, ...result });
    };
    const abort = () => {
      if (settled) return;
      failed = true;
      stopGroup(child, stopped);
      child.stdout.destroy();
      child.stderr.destroy();
      child.unref();
      finish({});
    };
    const timer = setTimeout(abort, Math.max(1, timeoutMs));
    signal?.addEventListener('abort', abort, { once: true });
    if (signal?.aborted) abort();
    for (const [name, stream] of [['stdout', child.stdout], ['stderr', child.stderr]]) {
      stream.once('error', abort).setEncoding('utf8').on('data', text => {
        bytes += Buffer.byteLength(text);
        if (bytes > MAX_OUTPUT_BYTES) return abort();
        if (name === 'stdout') stdout += text;
        else stderr += text;
      });
    }
    child.once('error', () => { failed = true; });
    child.once('close', code => finish({ code }));
  });
}

/** Run only whoami. Proxy settings fail closed if a CLI version tries to refresh online. */
export async function probeKiroOauth(file, { env = process.env, timeoutMs = 4000, signal } = {}) {
  const deadline = Date.now() + Math.max(1, timeoutMs);
  const probeEnv = {
    ...env,
    HTTP_PROXY: 'http://127.0.0.1:9', HTTPS_PROXY: 'http://127.0.0.1:9', ALL_PROXY: 'http://127.0.0.1:9',
    http_proxy: 'http://127.0.0.1:9', https_proxy: 'http://127.0.0.1:9', all_proxy: 'http://127.0.0.1:9',
    NO_PROXY: '', no_proxy: '', KIRO_LOG_NO_COLOR: '1', NO_COLOR: '1',
  };
  const cwd = env.HOME || env.USERPROFILE || undefined;
  const json = await runWhoami(file, ['whoami', '--format', 'json'], {
    env: probeEnv, cwd, timeoutMs: deadline - Date.now(), signal,
  });
  if (json.failed || json.code == null) return { status: 'unknown' };
  const result = kiroOauthFromJson(json.stdout);
  const parsed = result.status === 'unknown' ? kiroOauthFromText(json.stdout) : result;
  if (parsed.status !== 'unknown') {
    // Logged out is reported with exit 1; never trust an identity on failure.
    return json.code === 0 || (json.code === 1 && parsed.status === 'missing' && !parsed.detail)
      ? parsed : { status: 'unknown' };
  }
  const remaining = deadline - Date.now();
  if (remaining <= 0 || !unsupportedJsonFormat(json.stdout, json.stderr)) return { status: 'unknown' };
  const plain = await runWhoami(file, ['whoami'], {
    env: probeEnv, cwd, timeoutMs: remaining, signal,
  });
  if (plain.failed) return { status: 'unknown' };
  const legacy = kiroOauthFromText(plain.stdout);
  return plain.code === 0 || (plain.code === 1 && legacy.status === 'missing' && !legacy.detail)
    ? legacy : { status: 'unknown' };
}
