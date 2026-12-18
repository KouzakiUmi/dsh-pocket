// Serialized settings writes become visible only after the saved file is replaced.
import { randomUUID } from 'node:crypto';
import { mkdir, readFile, rename, rm, writeFile } from 'node:fs/promises';
import { dirname, join } from 'node:path';

export class SessionSettings {
  #file;
  #defaults;
  #value;
  #pending = Promise.resolve();

  constructor(dataRoot, defaults) {
    this.#file = join(dataRoot, 'session-settings.json');
    this.#defaults = { codexExtendedContext: false, ...defaults };
  }

  get pending() { return this.#pending; }

  update({ idleMinutes, maxLive, codexExtendedContext } = {}) {
    const result = this.#pending.then(async () => {
      let migrated = false;
      if (this.#value === undefined) {
        try { this.#value = JSON.parse(await readFile(this.#file, 'utf8')); }
        catch (error) {
          if (error.code !== 'ENOENT') throw error;
          this.#value = { ...this.#defaults };
        }
      }
      const current = this.#value && typeof this.#value === 'object' && !Array.isArray(this.#value) ? this.#value : {};
      const next = { ...current };
      if (typeof next.codexExtendedContext !== 'boolean') {
        next.codexExtendedContext = false;
        migrated = true;
      }
      if (idleMinutes === undefined && maxLive === undefined && codexExtendedContext === undefined && !migrated) return next;
      if (idleMinutes !== undefined) next.idleMinutes = idleMinutes;
      if (maxLive !== undefined) next.maxLive = maxLive;
      if (codexExtendedContext !== undefined) {
        if (typeof codexExtendedContext !== 'boolean') throw new TypeError('codexExtendedContext must be a boolean');
        next.codexExtendedContext = codexExtendedContext;
      }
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
