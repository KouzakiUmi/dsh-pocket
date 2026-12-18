import assert from 'node:assert/strict';
import { test } from 'node:test';
import { mountDshPeer } from '../bridge/dsh-go-bridge/lib/agents/dsh-peer.js';

const FULL = 'danger-full-access';
const BYPASS = 'bypassPermissions';
const WORK = 'workspace-write';
const READ = 'read-only';

// Model only the 0.3.0-rc.4 host's in-process interfaces. No real session or RPC.
function fixture({ initial = WORK, defaultMode } = {}) {
  const events = [{ type: 'permission/preset', data: { preset: initial } }];
  const listeners = {}, writes = [];
  const session = { id: 'one', header: { origin: 'user', cwd: '/fixture' }, snapshotEvents: () => events };
  const agent = { session, status: 'idle' };
  const active = new Map();
  const specs = {
    [FULL]: { sandbox: FULL, approval: 'never' },
    [WORK]: { sandbox: WORK, approval: 'ask' },
    [READ]: { sandbox: READ, approval: 'ask' },
  };
  let current = initial;
  function change(preset) {
    current = preset;
    const event = { type: 'permission/preset', data: { preset } };
    events.push(event);
    listeners['session/event'](session, event);
  }
  const services = {
    agents: active,
    sessionController: {
      async create() { active.set('one', agent); return { sessionId: 'one' }; },
      async resolveAgent(id) {
        if (id !== session.id) return { error: new Error('session missing') };
        active.set('one', agent);
        return { agent };
      },
    },
    permissionPresets: {
      names: Object.keys(specs),
      defaultPreset: WORK,
      specOf: name => specs[name],
      current(s) { assert.equal(s, session); return current; },
      setPreset({ sessionId, preset }) {
        assert.equal(sessionId, session.id);
        writes.push(preset);
        change(preset);
        return { currentValue: current };
      },
    },
  };
  const ctx = { on(name, listener) { listeners[name] = listener; }, get: key => services[key] };
  const { driver } = mountDshPeer(ctx, {
    wanted: () => true, getPeers: () => undefined, peerDefaults: { of: () => ({ mode: defaultMode }) },
  });
  const open = (mode, id) => driver.open('dsh', '/fixture', id, { mode });
  return { driver, agent, services, open, change, writes, specs };
}

test('only an explicit new seat choice grants DSH full access and reports the live permission', async () => {
  const f = fixture();
  const key = await f.open(FULL);
  assert.deepEqual(f.writes, [FULL]);
  assert.equal(f.driver.describe(key).mode, FULL);
  f.change(READ);
  assert.equal(f.driver.describe(key).mode, 'default');
  await f.open(FULL, 'one');
  assert.deepEqual(f.writes, [FULL], 'stale seat mode must not re-grant access on reopen');
  assert.equal(f.driver.describe(key).mode, 'default');
});

test('peer defaults and synthetic bypass never grant sandbox access', async () => {
  const f = fixture({ defaultMode: FULL });
  const key = await f.open();
  assert.equal(f.driver.describe(key).mode, 'default');
  await f.driver.setMode(key, BYPASS);
  assert.equal(f.driver.describe(key).mode, BYPASS);
  f.change(READ);
  assert.equal(f.driver.describe(key).mode, 'default');
  assert.deepEqual(f.writes, []);
});

test('explicit cold-session mode change resolves the exact DSH session and restores read-only on exit', async () => {
  const f = fixture({ initial: READ });
  const key = 'dsh/one';
  await f.driver.setMode(key, FULL);
  assert.equal(f.driver.describe(key).mode, FULL);
  await f.driver.setMode(key, BYPASS);
  assert.deepEqual(f.writes, [FULL, READ]);
  assert.equal(f.driver.describe(key).mode, BYPASS);
  await f.driver.setMode(key, 'default');
  assert.equal(f.driver.describe(key).mode, 'default');
  assert.deepEqual(f.writes, [FULL, READ]);
  await assert.rejects(f.driver.setMode('dsh/missing', FULL), { code: 'dsh-mode-failed' });
  f.agent.session.header.origin = 'subagent';
  await assert.rejects(f.driver.setMode(key, FULL), { code: 'dsh-mode-failed' });
  assert.deepEqual(f.writes, [FULL, READ]);
});

test('full-access defaults are not a downgrade target', async () => {
  const f = fixture({ initial: FULL });
  f.services.permissionPresets.defaultPreset = FULL;
  const key = await f.open();
  await f.driver.setMode(key, 'default');
  assert.deepEqual(f.writes, [READ]);
  assert.equal(f.driver.describe(key).mode, 'default');
});

test('rejects unsupported hosts and remapped presets without writing any synthetic full-access mode', async () => {
  for (const failing of ['absent', 'alias', 'veto', 'mismatch']) {
    const f = fixture();
    const key = await f.open();
    if (failing === 'absent') delete f.services.permissionPresets;
    if (failing === 'alias') f.specs[FULL] = f.specs[WORK];
    if (failing === 'veto') f.services.permissionPresets.setPreset = () => { throw new Error('denied'); };
    if (failing === 'mismatch') f.services.permissionPresets.setPreset = () => ({ currentValue: FULL });
    await assert.rejects(f.driver.setMode(key, FULL), { code: 'dsh-mode-failed' });
    assert.equal(f.driver.describe(key).mode, 'default');
    assert.deepEqual(f.writes, []);
  }
});

test('partial grant rolls back to the previous restrictive preset after a listener veto', async () => {
  const f = fixture({ initial: READ });
  const key = await f.open();
  const set = f.services.permissionPresets.setPreset;
  f.services.permissionPresets.setPreset = request => {
    const response = set(request);
    if (request.preset === FULL) throw new Error('approval veto');
    return response;
  };
  await assert.rejects(f.driver.setMode(key, FULL), { code: 'dsh-mode-failed' });
  assert.deepEqual(f.writes, [FULL, READ]);
  assert.equal(f.driver.describe(key).mode, 'default');
});

test('failed projection does not break room presence or grant authority', async () => {
  const f = fixture();
  const key = await f.open();
  f.services.permissionPresets.current = () => { throw new Error('not ready'); };
  assert.equal(f.driver.describe(key).mode, undefined);
  await assert.rejects(f.driver.setMode(key, FULL), { code: 'dsh-mode-failed' });
  assert.deepEqual(f.writes, []);
});

test('a veto during downgrade is visible and the previous grant remains visible', async () => {
  const f = fixture({ initial: FULL });
  const key = await f.open();
  f.services.permissionPresets.setPreset = () => { throw new Error('unavailable'); };
  await assert.rejects(f.driver.setMode(key, BYPASS), { code: 'dsh-mode-failed' });
  assert.equal(f.driver.describe(key).mode, FULL);
});

test('reopening an existing DSH seat cannot replay permissions or silently grant a replacement', async () => {
  const { Peers } = await import('../bridge/dsh-go-bridge/lib/agents/peers.js');
  const f = fixture();
  const peers = new Peers([f.driver]);
  const key = await f.open();
  await peers.open('dsh', '/fixture', key, undefined, { mode: FULL });
  assert.deepEqual(f.writes, []);

  const calls = [];
  const replacement = new Peers([{
    ...f.driver,
    describe: () => undefined,
    open: async (_agent, _cwd, id, options) => {
      if (id === 'missing') throw new Error('gone');
      if (id === 'denied') throw Object.assign(new Error('refused'), { code: 'dsh-mode-failed' });
      calls.push(options?.mode);
      return 'dsh/new';
    },
  }]);
  await assert.rejects(replacement.open('dsh', '/fixture', 'dsh/denied', undefined, { mode: FULL }), { code: 'dsh-mode-failed' });
  assert.equal(await replacement.open('dsh', '/fixture', 'dsh/missing', undefined, { mode: FULL }), 'dsh/new');
  assert.deepEqual(calls, [undefined]);
});

test('a real room opens DSH with its requested preset and rechecks a sleeping seat before logging a change', async t => {
  const { mkdtemp, rm } = await import('node:fs/promises');
  const { tmpdir } = await import('node:os');
  const { join } = await import('node:path');
  const { Peers } = await import('../bridge/dsh-go-bridge/lib/agents/peers.js');
  const { Rooms } = await import('../bridge/dsh-go-bridge/lib/agents/rooms.js');
  const { Node } = await import('../bridge/dsh-go-bridge/lib/hive/node.js');
  const root = await mkdtemp(join(tmpdir(), 'pocket-room-permission-'));
  const f = fixture({ initial: READ });
  const peers = new Peers([{...f.driver, sessions: () => [], deliver: async () => ({accepted: true})}]);
  const node = new Node('fixture');
  const rooms = peers.rooms = new Rooms({node, peers, dataRoot: root, phone: true});
  t.after(async () => {
    await rooms.dispose();
    await rm(root, {recursive: true, force: true});
  });
  const room = await rooms.open({agents: ['dsh'], text: 'test', modes: {dsh: FULL}});
  const key = await rooms.reach('room/' + room + '/dsh');
  assert.equal(f.driver.describe(key).mode, FULL);
  rooms.gone(key);
  f.services.agents.clear();
  await rooms.setSeatMode({room, seat: 'dsh', mode: 'default'});
  assert.deepEqual(f.writes, [FULL, READ]);
  assert.equal(f.driver.describe(key).mode, 'default');
  const size = node.feed('t/' + room).entries.size;
  delete f.specs[FULL];
  await assert.rejects(rooms.setSeatMode({room, seat: 'dsh', mode: FULL}), {code: 'dsh-mode-failed'});
  assert.equal(node.feed('t/' + room).entries.size, size);
});
