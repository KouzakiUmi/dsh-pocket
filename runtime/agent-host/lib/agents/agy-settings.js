// User-level Antigravity CLI settings (~/.gemini/antigravity-cli/settings.json).
// Serialized, atomic, symlink-safe updates that preserve unknown keys.
import { randomUUID } from 'node:crypto';
import { lstat, mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { homedir } from 'node:os';
import { dirname, join } from 'node:path';
import { AgentError } from './errors.js';

// /model writes labels as well as IDs. Never turn a saved "Gemini Neon (High)"
// into a blank role in Pocket. This field is JSON data, never a shell argument.
const MODEL_REF = /^[\p{L}\p{N}\p{M}_ ./():+\-]{1,256}$/u;
const plainObject = value => Boolean(value) && typeof value === 'object' && !Array.isArray(value);

function validateModel(name, value) {
  if (value === undefined) return;
  if (typeof value !== 'string' || (value !== '' && (!value.trim() || !MODEL_REF.test(value)))) {
    throw new AgentError('bad-request', `${name} must be a model label, id or empty string`);
  }
}

function project(raw) {
  const orch = plainObject(raw?.orchestrator) ? raw.orchestrator : {};
  return {
    orchestrator: {
      planner: orch.planner ?? '',
      executor: orch.executor ?? '',
    },
    useG1Credits: typeof raw?.useG1Credits === 'boolean' ? raw.useG1Credits : false,
  };
}

export class AgySettings {
  #file;
  #pending = Promise.resolve();

  constructor(file = join(homedir(), '.gemini', 'antigravity-cli', 'settings.json')) {
    this.#file = file;
  }

  read() {
    return this.#pending.then(() => this.#readRaw().then(({ data }) => project(data)));
  }

  update({ planner, executor, useG1Credits } = {}) {
    validateModel('planner', planner);
    validateModel('executor', executor);
    if (useG1Credits !== undefined && typeof useG1Credits !== 'boolean') {
      throw new AgentError('bad-request', 'useG1Credits must be a boolean');
    }
    if (planner === undefined && executor === undefined && useG1Credits === undefined) {
      return this.read();
    }
    const result = this.#pending.then(async () => {
      const { data, mode } = await this.#readRaw({ rejectSymlink: true });
      const next = { ...data };
      if (planner !== undefined || executor !== undefined) {
        const nextOrch = plainObject(next.orchestrator) ? { ...next.orchestrator } : {};
        if (planner !== undefined) {
          if (planner === '') delete nextOrch.planner;
          else nextOrch.planner = planner;
        }
        if (executor !== undefined) {
          if (executor === '') delete nextOrch.executor;
          else nextOrch.executor = executor;
        }
        if (Object.keys(nextOrch).length > 0) next.orchestrator = nextOrch;
        else delete next.orchestrator;
      }
      if (useG1Credits !== undefined) next.useG1Credits = useG1Credits;
      await mkdir(dirname(this.#file), { recursive: true });
      const temporary = `${this.#file}.${randomUUID()}.tmp`;
      try {
        await writeFile(temporary, `${JSON.stringify(next, null, 2)}\n`, { mode: mode ?? 0o600 });
        await rename(temporary, this.#file);
      } catch (error) {
        await rm(temporary, { force: true });
        throw error;
      }
      return project(next);
    });
    this.#pending = result.catch(() => {});
    return result;
  }

  async #readRaw({ rejectSymlink = false } = {}) {
    let info;
    try {
      info = await lstat(this.#file);
    } catch (error) {
      if (error?.code === 'ENOENT') return { data: {}, mode: undefined };
      throw error;
    }
    if (info.isSymbolicLink()) {
      if (rejectSymlink) throw new AgentError('bad-request', 'agy settings.json must not be a symlink');
      throw new AgentError('settings-unreadable', 'agy settings.json must not be a symlink');
    }
    if (!info.isFile()) {
      throw new AgentError('settings-unreadable', 'agy settings.json is not a regular file');
    }
    let parsed;
    try {
      parsed = JSON.parse(await readFile(this.#file, 'utf8'));
    } catch {
      throw new AgentError('settings-unreadable', 'agy settings.json is not valid JSON');
    }
    if (!plainObject(parsed)) {
      throw new AgentError('settings-unreadable', 'agy settings.json must contain a JSON object');
    }
    if ((parsed.orchestrator !== undefined && !plainObject(parsed.orchestrator)) ||
        (parsed.useG1Credits !== undefined && typeof parsed.useG1Credits !== 'boolean')) {
      throw new AgentError('settings-unreadable', 'unrecognized agy settings format');
    }
    for (const role of ['planner', 'executor']) {
      const value = parsed.orchestrator?.[role];
      if (value !== undefined && (typeof value !== 'string' || value.length > 256 || /[\u0000-\u001f\u007f]/.test(value))) {
        throw new AgentError('settings-unreadable', 'unrecognized agy model reference');
      }
    }
    return { data: parsed, mode: info.mode & 0o777 };
  }
}
