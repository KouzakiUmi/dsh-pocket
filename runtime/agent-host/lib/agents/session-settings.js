// Serialized settings writes become visible only after the saved file is replaced.
import { randomUUID } from 'node:crypto';
import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';
import { AgentError } from './errors.js';

// Pocket bounds these two positive budgets. Never accept arbitrary thread
// settings or let an old/malformed disk entry change approval or sandbox policy.
const budgets = new Map([
  ['project_doc_max_bytes', [1024, 1048576]],
  ['tool_output_token_limit', [512, 65536]],
]);

function codexOptions(values, previous) {
  const next = { ...previous };
  if (!values || typeof values !== 'object' || Array.isArray(values)) {
    if (previous) throw new AgentError('bad-request', 'codexLaunch must be an object');
    return Object.freeze(next);
  }
  for (const [key, value] of Object.entries(values)) {
    const range = budgets.get(key);
    if (!range || value !== null && (!Number.isSafeInteger(value) || value < range[0] || value > range[1])) {
      if (previous) throw new AgentError('bad-request', 'invalid Codex launch budget');
      continue;
    }
    if (value === null) delete next[key];
    else next[key] = value;
  }
  return Object.freeze(next);
}

export class SessionSettings {
  #file;
  #defaults;
  #value;
  #pending = Promise.resolve();

  constructor(dataRoot, defaults) {
    this.#file = join(dataRoot, 'session-settings.json');
    this.#defaults = { ...defaults };
  }

  get pending() { return this.#pending; }

  update({ idleMinutes, maxLive, codexLaunch, piTransport } = {}) {
    const result = this.#pending.then(async () => {
      if (this.#value === undefined) {
        try { this.#value = JSON.parse(await readFile(this.#file, 'utf8')); }
        catch (error) {
          if (error.code !== 'ENOENT') throw error;
          this.#value = { ...this.#defaults };
        }
      }
      const current = this.#value && typeof this.#value === 'object' && !Array.isArray(this.#value) ? this.#value : {};
      const next = { ...current, codexLaunch: codexOptions(current.codexLaunch) };
      // Ignore the retired override even on read-only hosts. Drop it on the next settings write.
      delete next.codexExtendedContext;
      if (piTransport !== undefined && piTransport !== 'rpc' && piTransport !== 'acp') {
        throw new AgentError('bad-request', 'piTransport must be rpc or acp');
      }
      next.piTransport = piTransport ?? (current.piTransport === 'rpc' ? 'rpc' : 'acp');
      if (idleMinutes === undefined && maxLive === undefined && codexLaunch === undefined && piTransport === undefined) return next;
      if (codexLaunch !== undefined) next.codexLaunch = codexOptions(codexLaunch, next.codexLaunch);
      if (idleMinutes !== undefined) next.idleMinutes = idleMinutes;
      if (maxLive !== undefined) next.maxLive = maxLive;
      await mkdir(dirname(this.#file), { recursive: true });
      const temporary = `${this.#file}.${randomUUID()}.tmp`;
      try {
        await writeFile(temporary, `${JSON.stringify(next)}\n`, { mode: 0o600 });
        await rename(temporary, this.#file);
      } catch (error) {
        await rm(temporary, { force: true });
        throw error;
      }
      this.#value = next;
      return { ...next };
    });
    this.#pending = result.catch(() => {});
    return result;
  }
}
