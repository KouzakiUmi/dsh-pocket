// Session catalog management: capability flags, session-rename (live & offline),
// session-delete (Claude hard delete vs Codex archive closing live session first),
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

function fixture(t, Hub, commands, run) {
  const root = mkdtempSync(join(tmpdir(), 'agent-session-mgmt-'));
  const events = [];
  const makeBackend = (id, catalog, capabilities = {}) => ({
    id,
    descriptor: { label: id },
    detect: async () => ({ installed: true }),
    catalog,
    async open(target) {
      return {
        ref: { backendId: id, sessionId: target.sessionId },
        cwd: target.cwd ?? root,
        status: 'idle',
        capabilities,
        history: async () => [],
        subscribe: () => () => {},
        async dispose() { events.push(['dispose', id, target.sessionId]); },
      };
    },
  });
  const claude = makeBackend(
    'claude',
    {
      list: async () => [],
      rename: async (sid, title, cwd) => { events.push(['claude.catalog.rename', sid, title, cwd]); },
      delete: async (sid, cwd) => { events.push(['claude.catalog.delete', sid, cwd]); },
    },
    { rename: { rename: async title => { events.push(['claude.live.rename', title]); } } },
  );
  const codex = makeBackend(
    'codex',
    {
      list: async () => [],
      rename: async (sid, title, cwd) => { events.push(['codex.catalog.rename', sid, title, cwd]); },
      delete: async (sid, cwd) => { events.push(['codex.catalog.delete', sid, cwd]); },
    },
  );
  const acp = makeBackend('acp:demo', { list: async () => [] });
  const hub = new Hub({
    dataRoot: root,
    maxLive: 4,
    load: async () => ({
      claudeBackend: claude, codexBackend: codex,
      ACP_PRESETS: [{ key: 'demo', label: 'Demo', command: 'demo', args: ['acp'] }],
      createAcpBackend: spec => { assert.equal(spec.key, 'demo'); return acp; },
    }),
  });
  const ops = commands(hub);
  t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
  return {
    root,
    events,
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
    assert.equal(byId.codex.canRename, true);
    assert.equal(byId.codex.canArchive, true);
    assert.equal(byId.codex.canDelete, false);
    assert.equal(byId['acp:demo'].canRename, false);
    assert.equal(byId['acp:demo'].canArchive, false);
    assert.equal(byId['acp:demo'].canDelete, false);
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
    await f.open('claude', 'live');
    assert.deepEqual(
      ok(await f.call({ op: 'session-rename', backend: 'claude', sessionId: 'live', title: 'Live title', cwd: f.root })),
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

    await f.open('codex', 'c1');
    assert.deepEqual(
      ok(await f.call({ op: 'session-delete', backend: 'codex', sessionId: 'c1', cwd: f.root })),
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
