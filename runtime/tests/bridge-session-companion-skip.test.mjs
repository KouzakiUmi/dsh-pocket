import assert from 'node:assert/strict';
import test from 'node:test';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { apply } from '../bridge/dsh-go-bridge/lib/index.js';
import { FULL_PRESET } from '../bridge/dsh-go-bridge/lib/companion/prompt-context.js';

for (const companionEnabled of [true, false]) {
  test(`bridge agent-created hook accepts new and resumed sessions (companion ${companionEnabled})`, t => {
    const previous = process.env.DSH_ROOT_NO_COMPANION;
    process.env.DSH_ROOT_NO_COMPANION = companionEnabled ? '0' : '1';
    const handlers = new Map(), stops = [], compared = [];
    t.after(async () => {
      if (previous === undefined) delete process.env.DSH_ROOT_NO_COMPANION;
      else process.env.DSH_ROOT_NO_COMPANION = previous;
      for (const stop of stops.reverse()) await stop();
    });
    const { env } = process;
    const previousHome = env.DSH_HOME, previousPath = env.PATH;
    const home = mkdtempSync(join(tmpdir(), 'pocket-session-'));
    const peers = [];
    env.DSH_HOME = home;
    env.PATH = home;
    // Presence check only; the fixture executable is never launched.
    writeFileSync(join(home, process.platform === 'win32' ? 'codex.exe' : 'codex'), '', { mode: 0o700 });
    t.after(() => {
      if (previousHome === undefined) delete env.DSH_HOME;
      else env.DSH_HOME = previousHome;
      if (previousPath === undefined) delete env.PATH;
      else env.PATH = previousPath;
      rmSync(home, { recursive: true, force: true });
    });
    const ctx = {
      get(name) {
        if (name === 'agentPresets') return { presetForSession(session) {
          compared.push(session.id);
          return session.preset;
        } };
      },
      on(name, listener) {
        if (!handlers.has(name)) handlers.set(name, []);
        handlers.get(name).push(listener);
      },
      provide() {}, inject() {},
      effect(start) { const stop = start(); if (typeof stop === 'function') stops.push(stop); },
    };
    apply(ctx, { persist: false });
    assert.ok(handlers.get('agent/created')?.length);
    const emit = (id, preset, origin) => {
      const agent = { id, session: { id, preset, header: { origin } }, ctx: {
        plugin(plugin) { assert.equal(plugin.name, 'dsh-go-peers'); peers.push(id); },
      } };
      for (const listener of handlers.get('agent/created')) listener({ agent });
    };
    emit('new', 'ordinary', 'user');
    emit('resumed', 'ordinary', 'user');
    emit('companion', FULL_PRESET, 'user');
    emit('subagent', 'ordinary', 'subagent');
    assert.deepEqual(compared, companionEnabled ? ['new', 'resumed', 'companion'] : []);
    assert.deepEqual(peers, companionEnabled ? ['new', 'resumed'] : ['new', 'resumed', 'companion']);
  });
}
