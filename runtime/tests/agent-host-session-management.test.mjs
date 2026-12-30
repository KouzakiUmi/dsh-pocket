// Session catalog management: capability flags, session-rename (live & offline),
// Pocket's guarded session-delete and the upstream offline session-archive,
// and unsupported rejection for ACP backends without catalog mutation hooks.
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { AgentHub as HostHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands as hostCommands, runAgentCommand as hostRun } from '../agent-host/lib/agents/commands.js';
import { AgentHub as BridgeHub } from '../bridge/dsh-go-bridge/lib/agents/hub.js';
import { createAgentCommands as bridgeCommands, runAgentCommand as bridgeRun } from '../bridge/dsh-go-bridge/lib/agents/commands.js';

const ok = reply => { assert.equal(reply.ok, true, JSON.stringify(reply.error)); return reply.result; };
const failed = (reply, code) => { assert.equal(reply.ok, false); assert.equal(reply.error.code, code, reply.error?.message); };

function fixture(t, Hub, commands, run, { peers } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'agent-session-mgmt-'));
  const events = [];
  const sessions = new Map();
  const makeBackend = (id, catalog, capabilities = {}) => ({
    id,
    descriptor: { label: id },
    detect: async () => ({ installed: true }),
    catalog,
    async open(target) {
      const session = {
        ref: { backendId: id, sessionId: target.sessionId },
        cwd: target.cwd ?? root,
        status: 'idle',
        capabilities,
        history: async () => [],
        subscribe: () => () => {},
        async dispose() { events.push(['dispose', id, target.sessionId]); },
      };
      sessions.set(id + '/' + target.sessionId, session);
      return session;
    },
  });
  const claude = makeBackend(
    'claude',
    {
      list: async () => [],
      info: async id => ({ id, backendId: 'claude', cwd: root }),
      rename: async (sid, title, cwd) => { events.push(['claude.catalog.rename', sid, title, cwd]); },
      delete: async (sid, cwd) => { events.push(['claude.catalog.delete', sid, cwd]); },
    },
    { rename: { rename: async title => { events.push(['claude.live.rename', title]); } } },
  );
  const codex = makeBackend(
    'codex',
    {
      deleteAction: 'archive',
      list: async () => [],
      info: async id => ({ id, backendId: 'codex', cwd: root }),
      rename: async (sid, title, cwd) => { events.push(['codex.catalog.rename', sid, title, cwd]); },
      delete: async (sid, cwd) => { events.push(['codex.catalog.delete', sid, cwd]); },
    },
  );
  const acp = makeBackend('acp:demo', { list: async () => [] });
  const hub = new Hub({
    dataRoot: root,
    maxLive: 4, peers,
    load: async () => ({
      claudeBackend: claude, codexBackend: codex,
      ACP_PRESETS: [{ key: 'demo', label: 'Demo', command: 'demo', args: ['acp'] }],
      createAcpBackend: spec => { assert.equal(spec.key, 'demo'); return acp; },
    }),
  });
  const ops = commands(hub);
  t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
  return {
    root, events, hub, sessions, codex, claude, acp,
    call: msg => run(ops, msg),
    open: (backendId, sessionId) => hub.start({ backendId, target: { kind: 'resume', sessionId, cwd: root } }),
  };
}

for (const [name, Hub, commands, run] of [['host', HostHub, hostCommands, hostRun], ['bridge', BridgeHub, bridgeCommands, bridgeRun]]) {
  test(`${name}: list exposes catalog rename/archive/delete capabilities per backend`, async t => {
    const f = fixture(t, Hub, commands, run);
    const rows = ok(await f.call({ op: 'list', lang: 'en', refresh: true })).backends;
    const byId = Object.fromEntries(rows.map(r => [r.id, r]));
    assert.equal(byId.claude.canRename, true);
    assert.equal(byId.claude.canArchive, false);
    assert.equal(byId.claude.canDelete, true);
    assert.equal(byId.claude.canDeleteSessions, true);
    assert.equal(byId.claude.canArchiveSessions, undefined);
    assert.equal(byId.claude.canGuardSessionMutations, true);
    assert.equal(byId.codex.canRename, true);
    assert.equal(byId.codex.canArchive, true);
    assert.equal(byId.codex.canDelete, false);
    assert.equal(byId.codex.canArchiveSessions, true);
    assert.equal(byId.codex.canDeleteSessions, undefined);
    assert.equal(byId.codex.canGuardSessionMutations, true);
    assert.equal(byId['acp:demo'].canRename, false);
    assert.equal(byId['acp:demo'].canArchive, false);
    assert.equal(byId['acp:demo'].canDelete, false);
    assert.equal(byId['acp:demo'].canGuardSessionMutations, undefined);
  });

  test(`${name}: session-rename uses live rename when active, catalog rename when offline, and rejects invalid/ACP`, async t => {
    const f = fixture(t, Hub, commands, run);
    failed(await f.call({ op: 'session-rename', backend: 'claude', sessionId: 's1', title: '   ' }), 'bad-request');
    failed(await f.call({ op: 'session-rename', backend: 'claude', sessionId: 's1', title: 'x'.repeat(201) }), 'bad-request');
    failed(await f.call({ op: 'session-rename', backend: 'acp:demo', sessionId: 's1', title: 'Renamed' }), 'unsupported');

    assert.deepEqual(
      ok(await f.call({ op: 'session-rename', backend: 'claude', sessionId: 'off', title: '  Offline  ', cwd: f.root })),
      { id: 'off', title: 'Offline' },
    );
    const { instanceId } = await f.hub.view(await f.open('claude', 'live'));
    assert.deepEqual(
      ok(await f.call({ op: 'session-rename', backend: 'claude', sessionId: 'live', title: 'Live title', cwd: f.root, instanceId })),
      { id: 'live', title: 'Live title' },
    );
    assert.deepEqual(f.events, [
      ['claude.catalog.rename', 'off', 'Offline', f.root],
      ['claude.live.rename', 'Live title'],
    ]);
  });

  test(`${name}: session-delete distinguishes Claude delete from Codex archive and closes live sessions first`, async t => {
    const f = fixture(t, Hub, commands, run);
    failed(await f.call({ op: 'session-delete', backend: 'acp:demo', sessionId: 's1' }), 'unsupported');

    const { instanceId } = await f.hub.view(await f.open('codex', 'c1'));
    assert.deepEqual(
      ok(await f.call({ op: 'session-delete', backend: 'codex', sessionId: 'c1', cwd: f.root, instanceId })),
      { action: 'archived' },
    );
    assert.deepEqual(f.events, [
      ['dispose', 'codex', 'c1'],
      ['codex.catalog.delete', 'c1', f.root],
    ]);

    f.events.length = 0;
    assert.deepEqual(
      ok(await f.call({ op: 'session-delete', backend: 'claude', sessionId: 's2', cwd: f.root })),
      { action: 'deleted' },
    );
    assert.deepEqual(f.events, [['claude.catalog.delete', 's2', f.root]]);
  });

  test(`${name}: upstream archive and delete stay offline, backend-specific and invalidate every folder`, async t => {
    const f = fixture(t, Hub, commands, run);
    for (const [backend, op] of [['codex', 'session-archive'], ['claude', 'session-delete']]) {
      const target = { op, backend, sessionId: 'saved', cwd: f.root };
      const entries = new Set(['saved', 'live']);
      const catalog = f[backend].catalog;
      catalog.list = async () => [...entries].map(id => ({ id, cwd: f.root, title: { text: id } }));
      const remove = catalog.delete;
      catalog.delete = async (id, cwd) => { entries.delete(id); await remove(id, cwd); };
      const list = async cwd => (await f.hub.sessions(backend, { cached: true, cwd })).map(row => row.id);
      for (const cwd of [undefined, f.root]) assert.deepEqual(await list(cwd), ['saved', 'live']);
      failed(await f.call({ ...target, cwd: '/other' }), 'session-not-found');
      failed(await f.call({ ...target, cwd: '' }), 'bad-request');
      failed(await f.call({ ...target, backend: 'acp:demo' }), 'unsupported');
      failed(await f.call({ ...target, op: 'session-archive', backend: 'claude' }), 'unsupported');
      const liveKey = await f.open(backend, 'live');
      const { instanceId } = await f.hub.view(liveKey);
      for (const action of [op, 'session-delete', 'session-rename']) {
        failed(await f.call({ ...target, op: action, sessionId: 'live', title: 'New' }), 'session-live');
      }
      if (op === 'session-archive') {
        failed(await f.call({ ...target, sessionId: 'live', instanceId }), 'session-live');
      }
      assert.equal((await f.hub.view(liveKey)).instanceId, instanceId);
      assert.deepEqual(f.events, []);
      assert.deepEqual(ok(await f.call(target)), backend === 'codex' ? {} : { action: 'deleted' });
      assert.deepEqual(f.events.splice(0), [[backend + '.catalog.delete', 'saved', f.root]]);
      for (const cwd of [undefined, f.root]) assert.deepEqual(await list(cwd), ['live']);
    }
  });

  test(`${name}: delete hooks without an explicit archive contract or a Claude lookup stay inaccessible`, async t => {
    const f = fixture(t, Hub, commands, run);
    delete f.codex.catalog.deleteAction;
    delete f.claude.catalog.info;
    f.acp.catalog.delete = async () => { f.events.push(['acp.delete']); };
    f.acp.catalog.info = async id => ({ id, cwd: f.root });
    const rows = ok(await f.call({ op: 'list' })).backends;
    for (const row of rows) {
      assert.equal(row.canArchive, false);
      assert.equal(row.canDelete, false);
      assert.equal(row.canArchiveSessions, undefined);
      assert.equal(row.canDeleteSessions, undefined);
      for (const op of ['session-delete', 'session-archive']) {
        failed(await f.call({ op, backend: row.id, sessionId: 'saved', cwd: f.root }), 'unsupported');
      }
    }
    assert.deepEqual(f.events, []);
  });

  test(`${name}: normal rename can pin its live process, including after another login`, async t => {
    const f = fixture(t, Hub, commands, run);
    const key = await f.open('claude', 'same');
    const old = (await f.hub.view(key)).instanceId;
    await f.hub.close(key);
    await f.open('claude', 'same');
    f.events.length = 0;
    const session = f.sessions.get(key);
    session.capabilities.auth = { login: async () => {} };
    await f.hub.auth(key, 'login');
    const { instanceId } = await f.hub.view(key);
    const message = { op: 'rename', key, title: 'New' };
    failed(await f.call({ ...message, instanceId: old }), 'not-live');
    failed(await f.call({ ...message, instanceId: null }), 'not-live');
    ok(await f.call({ ...message, instanceId }));
    ok(await f.call({ ...message, title: 'Legacy' }));
    assert.deepEqual(f.events, [['claude.live.rename', 'New'], ['claude.live.rename', 'Legacy']]);
    ok(await f.call({ op: 'session-delete', backend: 'claude', sessionId: 'same', cwd: f.root, instanceId }));
    assert.deepEqual(f.events.slice(-2), [['dispose', 'claude', 'same'], ['claude.catalog.delete', 'same', f.root]]);
  });

  test(`${name}: late close, rename and delete cannot act on a replacement at the same key`, async t => {
    const f = fixture(t, Hub, commands, run);
    const key = await f.open('codex', 'same');
    const old = (await f.hub.view(key)).instanceId;
    ok(await f.call({ op: 'close', key, instanceId: old }));
    failed(await f.call({ op: 'close', key, instanceId: old }), 'not-live');
    await f.open('codex', 'same');
    const current = (await f.hub.view(key)).instanceId;
    f.events.length = 0;
    failed(await f.call({ op: 'close', key, instanceId: old }), 'not-live');
    for (const op of ['session-rename', 'session-delete']) {
      const target = { op, backend: 'codex', sessionId: 'same', cwd: f.root, title: 'change' };
      failed(await f.call({ ...target, instanceId: old }), 'not-live');
      failed(await f.call({ ...target, expectInactive: true }), 'session-changed');
      failed(await f.call({ ...target, instanceId: current, cwd: '/other' }), 'session-changed');
      failed(await f.call({ ...target, instanceId: current, expectInactive: true }), 'bad-request');
      failed(await f.call({ ...target, cwd: 'x'.repeat(4097) }), 'bad-request');
      failed(await f.call({ ...target, expectInactive: 'yes' }), 'bad-request');
    }
    assert.deepEqual(f.events, []);
    assert.equal((await f.hub.view(key)).instanceId, current);
    failed(await f.call({ op: 'close', key, instanceId: null }), 'not-live');
    ok(await f.call({ op: 'session-delete', backend: 'codex', sessionId: 'same', cwd: f.root, instanceId: current }));
    assert.deepEqual(f.events, [['dispose', 'codex', 'same'], ['codex.catalog.delete', 'same', f.root]]);
  });

  test(`${name}: catalog lookup must confirm the exact saved directory before any mutation`, async t => {
    const f = fixture(t, Hub, commands, run);
    const target = { backend: 'claude', sessionId: 'saved', cwd: f.root, title: 'new', expectInactive: true };
    for (const info of [undefined, { id: 'other', cwd: f.root }, { id: 'saved', cwd: '/different' },
      { id: 'saved', cwd: f.root, backendId: 'codex' }]) {
      f.claude.catalog.info = async () => info;
      for (const op of ['session-rename', 'session-delete']) {
        failed(await f.call({ ...target, op }), 'session-changed');
      }
    }
    assert.deepEqual(f.events, []);
    f.claude.catalog.info = async (id, cwd) => ({ id, cwd });
    ok(await f.call({ ...target, op: 'session-rename' }));
    ok(await f.call({ ...target, op: 'session-delete' }));
    assert.deepEqual(f.events, [
      ['claude.catalog.rename', 'saved', 'new', f.root], ['claude.catalog.delete', 'saved', f.root],
    ]);
  });

  test(`${name}: a confirmed offline removal cannot pass a concurrent live open`, async t => {
    const f = fixture(t, Hub, commands, run);
    const opening = f.open('codex', 'same');
    const deleting = f.call({ op: 'session-delete', backend: 'codex', sessionId: 'same', cwd: f.root, expectInactive: true });
    const key = await opening;
    failed(await deleting, 'session-changed');
    assert.equal((await f.hub.view(key)).sessionId, 'same');
    assert.deepEqual(f.events, []);
  });

  test(`${name}: failed retirement or a login during retirement prevents a catalog delete`, async t => {
    const f = fixture(t, Hub, commands, run);
    const other = await f.open('claude', 'other');
    f.sessions.get(other).capabilities.auth = { login: async () => {} };
    for (const id of ['failure', 'changed']) {
      const key = await f.open('claude', id);
      const { instanceId } = await f.hub.view(key);
      f.sessions.get(key).dispose = async () => {
        if (id === 'failure') throw new Error('process did not exit');
        await f.hub.auth(other, 'login');
      };
      failed(await f.call({ op: 'session-delete', backend: 'claude', sessionId: id, instanceId, cwd: f.root }),
        id === 'failure' ? 'failed' : 'catalog-stale');
    }
    assert.deepEqual(f.events, []);
  });

  test(`${name}: a retiring process still owns its directory until disposal succeeds`, async t => {
    const f = fixture(t, Hub, commands, run);
    const key = await f.open('claude', 'retiring');
    let release;
    f.sessions.get(key).dispose = () => new Promise(resolve => { release = resolve; });
    const closing = f.hub.close(key);
    const deletion = f.call({ op: 'session-delete', backend: 'claude', sessionId: 'retiring', cwd: f.root, expectInactive: true });
    await new Promise(resolve => setImmediate(resolve));
    const before = [...f.events];
    release();
    await closing;
    ok(await deletion);
    assert.deepEqual(before, []);
    assert.deepEqual(f.events, [['claude.catalog.delete', 'retiring', f.root]]);
  });

  test(`${name}: a changed catalog source aborts before closing the running thread`, async t => {
    const f = fixture(t, Hub, commands, run);
    let source = 'initial';
    f.codex.catalog.snapshotKey = () => source;
    const key = await f.open('codex', 'live');
    const { instanceId } = await f.hub.view(key);
    const request = { backend: 'codex', sessionId: 'live', instanceId, title: 'New', cwd: f.root };
    for (const op of ['session-delete', 'session-rename']) {
      source = 'initial';
      const mutation = f.call({ ...request, op });
      source = 'other';
      failed(await mutation, 'session-changed');
      // A fresh request for this exact live instance still belongs to its old home.
      failed(await f.call({ ...request, op }), 'session-changed');
      source = 'initial';
      f.codex.catalog.info = async (id, cwd) => { source = 'other'; return { id, cwd }; };
      failed(await f.call({ ...request, op }), 'session-changed');
      delete f.codex.catalog.info;
    }
    assert.deepEqual(f.events, []);
    assert.equal((await f.hub.view(key)).instanceId, instanceId);
  });

  test(`${name}: archive retires peer history even when the CLI can still preview archived sessions`, async t => {
    const peers = [{ owns: key => key.startsWith('dsh/'), agents: async () => [], sessions: () => [] }];
    const f = fixture(t, Hub, commands, run, { peers });
    const caller = await f.open('claude', 'caller');
    const source = await f.open('codex', 'saved');
    const { instanceId } = await f.hub.view(source);
    f.codex.catalog.preview = async () => ({ events: [{ type: 'user.message', id: 'u', text: 'archived' }] });
    ok(await f.call({ op: 'session-delete', backend: 'codex', sessionId: 'saved', instanceId, cwd: f.root }));
    await assert.rejects(f.hub.peers.call(caller, 'read', { from: source }), /there is no conversation/);
    await assert.rejects(f.hub.peers.call(caller, 'send', { to: source, message: 'wake' }), /there is no codex\/saved/);
    await assert.rejects(f.hub.resumeRetired({
      backendId: 'codex', instanceId, target: { kind: 'resume', sessionId: 'saved', cwd: f.root },
    }), { code: 'session-changed' });
    assert.deepEqual(f.hub.liveSessions().map(row => row.key), [caller]);
  });

  test(`${name}: quota identity survives discovery, rotates on login and fences stale calls for every live observer`, async t => {
    const root = mkdtempSync(join(tmpdir(), 'agent-quota-scope-'));
    const emits = new Map(), pushes = [];
    const old = Promise.withResolvers();
    let calls = 0;
    const codex = {
      id: 'codex', descriptor: { label: 'Codex' }, detect: async () => ({ installed: true }),
      open: async ({ sessionId }) => ({
        ref: { backendId: 'codex', sessionId }, cwd: root, status: 'idle',
        capabilities: {
          accountQuota: { read: async () => ++calls === 1 ? old.promise : { kind: 'ok', buckets: [{ balance: '2' }] } },
          auth: { login: async () => {} },
        },
        subscribe: send => { emits.set(sessionId, send); return () => {}; },
        history: async () => [], dispose: async () => {},
      }),
    };
    const hub = new Hub({
      dataRoot: root, maxLive: 2,
      load: async () => ({ claudeBackend: { id: 'claude', descriptor: { label: 'Claude' } }, codexBackend: codex, ACP_PRESETS: [] }),
    });
    t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
    const ops = commands(hub);
    const open = sessionId => hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId, cwd: root } });
    const key = await open('a'), other = await open('b');
    const first = hub.attach(key, msg => pushes.push(msg));
    const second = hub.attach(other, msg => pushes.push(msg));
    assert.match(first.quotaScope, /^[a-f0-9-]{36}$/);
    assert.notEqual(first.quotaScope, second.quotaScope);
    ok(await run(ops, { op: 'list', only: ['codex'], refresh: true }));
    assert.equal((await hub.view(key)).quotaScope, first.quotaScope);
    assert.equal(calls, 0);
    assert.equal(pushes.length, 0);

    const read = quotaScope => run(ops, { op: 'account-quota', key, instanceId: first.instanceId, quotaScope });
    const pending = read(first.quotaScope);
    assert.equal(calls, 1);
    emits.get('a')([{ type: 'account.changed' }]);
    const changed = await hub.view(key);
    assert.notEqual(changed.quotaScope, first.quotaScope);
    assert.notEqual((await hub.view(other)).quotaScope, second.quotaScope);
    assert.equal(changed.instanceId, first.instanceId);
    assert.equal(pushes.length, 2);
    for (const msg of pushes) {
      assert.deepEqual(msg.events, [{ type: 'account.changed', quotaScope: (await hub.view(msg.key)).quotaScope }]);
    }
    failed(await read(first.quotaScope), 'account-changed');
    assert.equal(ok(await read(changed.quotaScope)).buckets[0].balance, '2');
    old.resolve({ kind: 'ok', buckets: [{ balance: '1' }] });
    assert.deepEqual(ok(await pending), { kind: 'unavailable' });
    assert.equal(calls, 2);
    await hub.auth(key, 'login');
    const reattached = hub.attach(key, () => {});
    assert.notEqual(reattached.quotaScope, changed.quotaScope);
    assert.equal(reattached.quotaScope, (await hub.view(key)).quotaScope);
    assert.equal(reattached.events.at(-1).quotaScope, reattached.quotaScope);
    assert.equal(calls, 2);
  });

  test(`${name}: concurrent account-quota calls share one in-flight read while sequential calls reread`, async t => {
    const root = mkdtempSync(join(tmpdir(), 'agent-quota-dedup-'));
    let calls = 0;
    let release;
    let gate = new Promise(resolve => { release = resolve; });
    const codex = {
      id: 'codex',
      descriptor: { label: 'codex' },
      detect: async () => ({ installed: true }),
      catalog: { list: async () => [] },
      async open(target) {
        return {
          ref: { backendId: 'codex', sessionId: target.sessionId },
          cwd: target.cwd ?? root,
          status: 'idle',
          capabilities: {
            accountQuota: {
              read: async () => {
                calls++;
                return await gate;
              },
            },
          },
          history: async () => [],
          subscribe: () => () => {},
          async dispose() {},
        };
      },
    };
    const hub = new Hub({
      dataRoot: root,
      maxLive: 2,
      load: async () => ({ claudeBackend: { id: 'claude' }, codexBackend: codex, ACP_PRESETS: [] }),
    });
    const ops = commands(hub);
    t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
    const key = await hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: 'q1', cwd: root } });
    const { instanceId } = await hub.view(key);
    const req = { op: 'account-quota', key, instanceId };
    const p1 = run(ops, req);
    const p2 = run(ops, req);
    release({ kind: 'ok', buckets: [{ label: 'codex', windows: [], balance: '1' }] });
    const [r1, r2] = await Promise.all([p1, p2]);
    assert.equal(ok(r1).buckets[0].balance, '1');
    assert.equal(ok(r2).buckets[0].balance, '1');
    assert.equal(calls, 1);

    gate = Promise.resolve({ kind: 'ok', buckets: [{ label: 'codex', windows: [], balance: '2' }] });
    assert.equal(ok(await run(ops, req)).buckets[0].balance, '2');
    assert.equal(calls, 2);
  });
}
