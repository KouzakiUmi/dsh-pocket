// Pi's RPC protocol is JSONL on stdio (LF, not the Unicode line separators
// accepted by some line readers). It is not ACP and must never be auto-retried.
import { execFile, spawn } from 'node:child_process';
import { existsSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { randomUUID } from 'node:crypto';
import { agentEnvironment } from './identity.js';
import { AgentError } from './errors.js';

const failed = () => new AgentError('pi-rpc-disconnected', 'Pi RPC disconnected. Reopen the conversation to check its history.');
const timeout = () => new AgentError('pi-rpc-timeout', 'Pi did not answer the RPC request in time.');
export const MAX_FRAME = 32 * 1024 * 1024;
const INVALID_PARAMS = new Set([
  'model', 'messages', 'input', 'tools', 'tool_choice', 'temperature', 'thinking',
  'reasoning', 'reasoning_effort', 'reasoning.effort', 'max_completion_tokens', 'max_tokens', 'max_output_tokens',
  'response_format', 'stream', 'stream_options', 'store', 'top_p', 'image_url',
]);

// Project provider failures to a closed vocabulary. Raw bodies may contain
// request headers, credentials, private prompts and provider diagnostics.
export function piFailure(raw) {
  const text = typeof raw === 'string' ? raw.slice(0, 8192).trim() : '';
  if (/^(?:Internal error: )?(?:HTTP )?400\b/i.test(text)) {
    let param;
    try {
      const body = JSON.parse(text.slice(text.indexOf('{')));
      param = body?.error?.param ?? body?.param;
    } catch { /* some providers send only a sentence */ }
    const safe = INVALID_PARAMS.has(param) ? ' (' + param + ')' : '';
    return new AgentError('pi-invalid-input', '400: The input you provided is invalid' + safe);
  }
  if (/^(?:HTTP )?(401|403)\b|^No API key\b|^Missing API key/i.test(text)) {
    return new AgentError('pi-auth', 'Pi authentication failed. Check the selected channel or sign in again.');
  }
  if (/^(?:HTTP )?429\b/.test(text)) return new AgentError('pi-rate-limit', '429: Pi provider rate limit reached.');
  if (/^No models? (?:selected|available|found)|^Model not found/i.test(text)) {
    return new AgentError('pi-model-unavailable', 'No model available. Select a configured Pi model before sending.');
  }
  if (text === 'Nothing to compact (session too small)') return new AgentError('pi-no-compaction', text);
  if (/^Unknown (?:command|RPC command)/i.test(text)) {
    return new AgentError('pi-rpc-version', 'This Pi version does not support the RPC command. Update Pi or choose ACP.');
  }
  return new AgentError('pi-rpc-error', 'Pi could not finish this request. Check the current model and connection.');
}

// Passing the original executable is important on Android. The direct runtime
// maps it into the guest. Never build shell commands out of workspace paths.
export function piCommandLine(executable) {
  if (executable && process.platform === 'win32' && /\.(cmd|bat)$/i.test(executable)) {
    const dir = dirname(executable);
    const cli = ['node_modules', '..'].map(root =>
      join(dir, root, '@earendil-works', 'pi-coding-agent', 'dist', 'bundle', 'cli.js')).find(file => existsSync(file));
    if (!cli) throw new AgentError('not-installed', 'Cannot locate the Pi CLI beside its Windows launcher.');
    executable = cli;
  }
  if (!executable) throw new AgentError('not-installed', 'Pi is not installed on this host.');
  if (process.platform === 'win32' && /\.[mc]?js$/i.test(executable)) return [process.execPath, [executable]];
  return [executable, []];
}

export function detectPi(executable) {
  const [file, args] = piCommandLine(executable);
  return new Promise(resolve => {
    execFile(file, [...args, '--version'], {
      windowsHide: true, env: agentEnvironment(process.env), timeout: 7000, killSignal: 'SIGKILL', maxBuffer: 16384,
    }, (error, stdout) => {
      const version = !error && stdout.match(/\b\d+\.\d+\.\d+(?:-[a-zA-Z0-9.-]+)?\b/)?.[0];
      resolve(version ? { installed: true, version } : { installed: false, hint: 'Pi could not report its version' });
    });
  });
}

export class PiProcess {
  #child;
  #closed;
  #closing;
  #stopped;
  #requests = new Map();
  #parts = [];
  #size = 0;
  #onEvent;
  #onExit;

  constructor(executable, cwd, sessionFile, onEvent, onExit) {
    const [file, args] = piCommandLine(executable);
    args.push('--mode', 'rpc', '--no-themes');
    if (sessionFile) args.push('--session', sessionFile);
    this.#onEvent = onEvent;
    this.#onExit = onExit;
    const child = this.#child = spawn(file, args, {
      cwd, stdio: ['pipe', 'pipe', 'pipe'], env: agentEnvironment(process.env),
      windowsHide: true, detached: process.platform !== 'win32',
    });
    this.#closed = new Promise(resolve => child.once('close', resolve));
    const disconnected = () => this.#fail(failed());
    child.once('error', disconnected);
    child.stdin.on('error', disconnected);
    child.stdout.on('error', disconnected);
    child.stderr.on('error', disconnected);
    child.stderr.resume(); // never send arbitrary CLI output to phone logs
    const consume = chunk => this.#consume(chunk);
    child.stdout.on('data', consume);
    child.once('exit', disconnected);
    child.once('close', () => {
      child.off('error', disconnected);
      child.off('exit', disconnected);
      child.stdout.off('data', consume);
      for (const pipe of child.stdio) pipe.off('error', disconnected);
    });
    child.once('close', disconnected);
  }

  #consume(chunk) {
    let start = 0;
    while (start < chunk.length && !this.#stopped) {
      const end = chunk.indexOf(10, start);
      const slice = chunk.subarray(start, end < 0 ? chunk.length : end);
      this.#size += slice.length;
      if (this.#size > MAX_FRAME) {
        this.#fail(new AgentError('pi-rpc-too-large', 'Pi returned too much data for this view. Reopen this chat using ACP.'));
        return;
      }
      this.#parts.push(slice);
      if (end < 0) break;
      const frame = this.#parts.length === 1 ? slice : Buffer.concat(this.#parts, this.#size);
      this.#parts = [];
      this.#size = 0;
      start = end + 1;
      if (!frame.length) continue;
      try {
        const event = JSON.parse(frame.toString('utf8'));
        if (event?.type === 'response') {
          const pending = this.#requests.get(event.id);
          if (!pending) continue;
          if (event.command !== pending.type || typeof event.success !== 'boolean') throw failed();
          clearTimeout(pending.timer);
          this.#requests.delete(event.id);
          if (event.success) pending.resolve(event.data);
          else pending.reject(piFailure(event.error));
        } else if (typeof event?.type === 'string') {
          this.#onEvent(event, frame.length);
        }
      } catch {
        // Malformed output must not turn into an unhandled stream exception.
        this.#fail(new AgentError('pi-rpc-protocol', 'Pi returned invalid RPC data. Check that the selected CLI supports RPC.'));
        return;
      }
    }
  }

  #send(payload) {
    if (this.#stopped || !this.#child.stdin.writable) throw this.#stopped ?? failed();
    this.#child.stdin.write(JSON.stringify(payload) + '\n');
  }

  call(type, fields = {}, ms = 12000) {
    if (this.#stopped) return Promise.reject(this.#stopped);
    if (this.#requests.size >= 32) return Promise.reject(new AgentError('agent-in-use', 'Pi has too many pending requests.'));
    const id = randomUUID();
    return new Promise((resolve, reject) => {
      const timer = setTimeout(() => {
        this.#requests.delete(id);
        reject(timeout());
      }, ms);
      timer.unref?.();
      this.#requests.set(id, { type, resolve, reject, timer });
      try { this.#send({ ...fields, type, id }); }
      catch {
        clearTimeout(timer);
        this.#requests.delete(id);
        reject(failed());
      }
    });
  }

  respond(id, value) { this.#send({ ...value, id, type: 'extension_ui_response' }); }

  #fail(error) {
    if (this.#stopped) return;
    this.#stopped = error;
    this.#parts = [];
    for (const pending of this.#requests.values()) {
      clearTimeout(pending.timer);
      pending.reject(error);
    }
    this.#requests.clear();
    if (!this.#closing) {
      this.dispose(true).catch(() => {});
      this.#onExit(error);
    }
  }

  dispose(urgent = false) {
    this.#closing ??= Promise.resolve().then(() => this.#close(urgent));
    return this.#closing;
  }

  async #close(urgent) {
    this.#fail(failed());
    const child = this.#child;
    // EOF invokes Pi's own shutdown, including any detached bash children.
    if (!child.stdin.destroyed) child.stdin.end();
    const wait = async ms => {
      let timer;
      try {
        return await Promise.race([this.#closed.then(() => true),
          new Promise(resolve => { timer = setTimeout(() => resolve(false), ms); })]);
      } finally { clearTimeout(timer); }
    };
    // A late prompt may already be executing. Do not give it an EOF grace period.
    if (!urgent && await wait(1500)) return;
    for (const signal of ['SIGTERM', 'SIGKILL']) {
      if (!child.pid || child.exitCode !== null || child.signalCode !== null) break;
      try {
        if (process.platform === 'win32' && signal === 'SIGKILL') {
          child.kill(signal);
        } else if (process.platform === 'win32') {
          execFile('taskkill.exe', ['/pid', String(child.pid), '/t', '/f'], { windowsHide: true, timeout: 1500 }, () => {});
        } else process.kill(-child.pid, signal);
      } catch { try { child.kill(signal); } catch { /* already stopped */ } }
      if (await wait(1200)) return;
    }
    child.stdin.destroy();
    child.stdout.destroy();
    child.stderr.destroy();
    if (child.exitCode === null && child.signalCode === null) throw failed();
  }
}
