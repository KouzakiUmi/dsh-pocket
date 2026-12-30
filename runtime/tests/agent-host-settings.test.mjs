// Host settings are persisted before taking effect and read before admission.
import assert from 'node:assert/strict';
import { mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

const MINUTE = 60_000;
const settle = () => new Promise(resolve => setImmediate(resolve));
const markers = ['DSH_GO_RUNTIME_ROOT', 'DSH_GO_OHOS_NATIVE_LIBRARY_DIR', 'IS_SANDBOX'];
const open = hub => hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/settings-fixture' } });

function fixture(t, Hub, commandOf, { phone = false, status = 'running', capabilities = {} } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'agent-settings-'));
  const hubs = [], sessions = [], hosts = [];
  let loads = 0;
  const backend = {
    id: 'codex', async open(_target, host) {
      hosts.push(host);
      const id = `s${sessions.length + 1}`;
      let listener;
      const session = {
        ref: { backendId: 'codex', sessionId: id }, cwd: '/settings-fixture', status, capabilities,
        history: async () => [],
        subscribe(receive) { listener = receive; return () => { listener = undefined; }; },
        emitStatus(next) { session.status = next; listener?.([{ type: 'session.status', status: next }]); },
        async dispose() { session.status = 'disposed'; },
      };
      sessions.push(session);
      return session;
    },
  };
  const restart = () => {
    const saved = markers.map(name => process.env[name]);
    for (const name of markers) delete process.env[name];
    if (phone) process.env.DSH_GO_RUNTIME_ROOT = '/fixture-phone';
    let hub;
    try {
      hub = new Hub({ dataRoot: root, load: async () => {
        loads++;
        return { claudeBackend: { id: 'claude' }, codexBackend: backend, ACP_PRESETS: [] };
      } });
    } finally {
      markers.forEach((name, i) => {
        if (saved[i] === undefined) delete process.env[name]; else process.env[name] = saved[i];
      });
    }
    hubs.push(hub);
    const command = commandOf(hub);
    return { hub, command, call: update => command({ op: 'settings', ...update }) };
  };
  t.after(async () => { for (const hub of hubs) await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
  return { ...restart(), restart, sessions, hosts, root, loads: () => loads };
}

function value(reply) {
  assert.equal(reply.ok, true, JSON.stringify(reply.error));
  return reply.result;
}

for (const [name, path] of [['host', '../agent-host/lib/agents/'], ['bridge', '../bridge/dsh-go-bridge/lib/agents/']]) {
  const [{ AgentHub }, { createAgentCommands, runAgentCommand }, { watchAgent }] = await Promise.all([
    import(new URL(`${path}hub.js`, import.meta.url)), import(new URL(`${path}commands.js`, import.meta.url)),
    import(new URL(`${path}watch.js`, import.meta.url)),
  ]);
  const commandOf = hub => {
    const commands = createAgentCommands(hub);
    return message => runAgentCommand(commands, message);
  };
  for (const phone of [false, true]) test(`${name}: settings expose ${phone ? 'phone' : 'computer'} defaults without loading a backend`, async t => {
    const f = fixture(t, AgentHub, commandOf, { phone });
    assert.deepEqual(value(await f.call()), {
      idleMinutes: phone ? 10 : 30, maxLive: phone ? 2 : 4, codexExtendedContext: false, codexLaunch: {}, phone,
    });
    assert.equal(f.loads(), 0);
  });

  test(`${name}: partial setting writes serialize and survive a new hub`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    const [idle, limit] = await Promise.all([f.call({ idleMinutes: 5 }), f.call({ maxLive: 8 })]);
    assert.deepEqual(value(idle), { idleMinutes: 5, maxLive: 4, codexExtendedContext: false, codexLaunch: {}, phone: false });
    assert.deepEqual(value(limit), { idleMinutes: 5, maxLive: 8, codexExtendedContext: false, codexLaunch: {}, phone: false });
    assert.deepEqual(value(await f.call({ idleMinutes: 60 })), {
      idleMinutes: 60, maxLive: 8, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    await f.hub.dispose();
    assert.deepEqual(value(await f.restart().call()), {
      idleMinutes: 60, maxLive: 8, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    assert.equal(f.loads(), 0);
  });

  test(`${name}: settings reject invalid boundary values without partially changing the other field`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    value(await f.call({ idleMinutes: 10, maxLive: 2 }));
    for (const idleMinutes of [1, '5']) {
      assert.equal((await f.call({ idleMinutes, maxLive: 3 })).error?.code, 'bad-request');
    }
    for (const maxLive of [9, 1.5]) {
      assert.equal((await f.call({ idleMinutes: 30, maxLive })).error?.code, 'bad-request');
    }
    assert.deepEqual(value(await f.call()), {
      idleMinutes: 10, maxLive: 2, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    assert.deepEqual(value(await f.restart().call()), {
      idleMinutes: 10, maxLive: 2, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
  });

  test(`${name}: codexExtendedContext is strict boolean, saved independently, and injected into open host`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    value(await f.call({ idleMinutes: 10, maxLive: 3 }));
    for (const codexExtendedContext of ['true', 1, null, {}]) {
      const reply = await f.call({ idleMinutes: 5, codexExtendedContext });
      assert.equal(reply.error?.code, 'bad-request');
    }
    assert.deepEqual(value(await f.call()), {
      idleMinutes: 10, maxLive: 3, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    assert.equal(f.hosts.length, 0);
    const key = await open(f.hub);
    assert.equal(f.hosts.length, 1);
    assert.equal(f.hosts[0].codexExtendedContext, false);
    value(await f.call({ codexExtendedContext: true }));
    assert.deepEqual(value(await f.call()), {
      idleMinutes: 10, maxLive: 3, codexExtendedContext: true, codexLaunch: {}, phone: false,
    });
    value(await f.call({ idleMinutes: 30 }));
    assert.deepEqual(value(await f.call()), {
      idleMinutes: 30, maxLive: 3, codexExtendedContext: true, codexLaunch: {}, phone: false,
    });
    await open(f.hub);
    assert.equal(f.hosts.length, 2);
    assert.equal(f.hosts[1].codexExtendedContext, true);
    await f.hub.dispose();
    const next = f.restart();
    assert.deepEqual(value(await next.call()), {
      idleMinutes: 30, maxLive: 3, codexExtendedContext: true, codexLaunch: {}, phone: false,
    });
    await open(next.hub);
    assert.equal(f.hosts.length, 3);
    assert.equal(f.hosts[2].codexExtendedContext, true);
    value(await next.call({ codexExtendedContext: false }));
    assert.deepEqual(value(await next.call()), {
      idleMinutes: 30, maxLive: 3, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    assert.equal(key.startsWith('codex/'), true);
  });

  test(`${name}: old settings file without codexExtendedContext migrates to false and stays false on rewrite`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    await f.hub.dispose();
    writeFileSync(join(f.root, 'session-settings.json'), JSON.stringify({ idleMinutes: 20, maxLive: 3 }));
    const migrated = f.restart();
    assert.deepEqual(value(await migrated.call()), {
      idleMinutes: 20, maxLive: 3, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    await migrated.hub.dispose();
    writeFileSync(join(f.root, 'session-settings.json'), JSON.stringify({
      idleMinutes: 20, maxLive: 3, codexExtendedContext: 'true',
    }));
    const coerced = f.restart();
    assert.deepEqual(value(await coerced.call()), {
      idleMinutes: 20, maxLive: 3, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
    value(await coerced.call({ maxLive: 4 }));
    await coerced.hub.dispose();
    const reloaded = f.restart();
    assert.deepEqual(value(await reloaded.call()), {
      idleMinutes: 20, maxLive: 4, codexExtendedContext: false, codexLaunch: {}, phone: false,
    });
  });

  test(`${name}: admission loads a saved limit and changing it does not close existing busy sessions`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    value(await f.call({ maxLive: 1 }));
    await f.hub.dispose();
    const next = f.restart();
    await open(next.hub);
    await assert.rejects(open(next.hub), { code: 'too-many-sessions' });
    value(await next.call({ maxLive: 2 }));
    await open(next.hub);
    value(await next.call({ maxLive: 1 }));
    assert.equal(next.hub.liveSessions().length, 2);
    assert(f.sessions.every(session => session.status === 'running'));
    await assert.rejects(open(next.hub), { code: 'too-many-sessions' });
  });

  test(`${name}: a changed idle interval applies to existing unobserved sessions`, async t => {
    t.mock.timers.enable({ apis: ['Date', 'setInterval'], now: 0 });
    const f = fixture(t, AgentHub, commandOf, { status: 'idle' });
    await open(f.hub);
    const watched = f.hub.attach(await open(f.hub), () => {});
    value(await f.call({ idleMinutes: 5 }));
    t.mock.timers.tick(4 * MINUTE);
    await settle();
    assert.equal(f.sessions[0].status, 'idle');
    t.mock.timers.tick(2 * MINUTE);
    await settle();
    assert.equal(f.sessions[0].status, 'disposed');
    assert.equal(f.sessions[1].status, 'idle');
    watched.detach();
    t.mock.timers.tick(6 * MINUTE);
    await settle();
    assert.equal(f.sessions[1].status, 'disposed');
  });

  test(`${name}: zero idle protects slow capability discovery and waits only for the last observer`, async t => {
    const listing = Promise.withResolvers(), entered = Promise.withResolvers();
    const f = fixture(t, AgentHub, commandOf, { status: 'idle', capabilities: {
      models: { current: () => ({ model: 'fixture' }), list: () => { entered.resolve(); return listing.promise; } },
    } });
    t.after(() => listing.resolve([]));
    const opening = f.command({ op: 'open', backend: 'codex', target: { kind: 'create', cwd: '/settings-fixture' } });
    await entered.promise;
    const watchedKey = await open(f.hub);
    const first = f.hub.attach(watchedKey, () => {}), last = f.hub.attach(watchedKey, () => {});
    const busyKey = await open(f.hub);
    f.sessions[2].emitStatus('running');
    value(await f.call({ idleMinutes: 0 }));
    assert.equal(f.sessions[0].status, 'idle', 'changing policy cannot strand an open');
    listing.resolve([]);
    const { key } = value(await opening);
    const watch = watchAgent(f.hub, key);
    assert.equal((await watch.next()).value.op, 'attached');
    await watch.return();
    assert.equal(f.sessions[0].status, 'disposed');
    assert.deepEqual(f.hub.liveSessions().map(live => live.key).sort(), [busyKey, watchedKey].sort());
    first.detach();
    assert.equal(f.sessions[1].status, 'idle');
    last.detach();
    assert.equal(f.sessions[1].status, 'disposed', 'the final detach applies zero immediately');
    assert.deepEqual(f.hub.liveSessions().map(live => live.key), [busyKey]);
  });

  test(`${name}: zero idle protects a running unary open that becomes idle before watch`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    value(await f.call({ idleMinutes: 0 }));
    const opened = value(await f.command({ op: 'open', backend: 'codex', target: { kind: 'create', cwd: '/settings-fixture' } }));
    f.sessions[0].emitStatus('requires-action');
    assert.equal(f.hub.liveSessions().length, 1);
    f.sessions[0].emitStatus('idle');
    assert.equal(f.sessions[0].status, 'idle');
    const watch = watchAgent(f.hub, opened.key);
    assert.equal((await watch.next()).value.op, 'attached');
    await watch.return();
    assert.equal(f.sessions[0].status, 'disposed');
    assert.deepEqual(f.hub.liveSessions(), []);
  });

  test(`${name}: a saved zero policy lets the first watch follow an idle unary open`, async t => {
    const f = fixture(t, AgentHub, commandOf, { status: 'idle' });
    value(await f.call({ idleMinutes: 0 }));
    await f.hub.dispose();
    const restarted = f.restart();
    const { key } = value(await restarted.command({ op: 'open', backend: 'codex', target: { kind: 'create', cwd: '/settings-fixture' } }));
    const watch = watchAgent(restarted.hub, key);
    assert.equal((await watch.next()).value.op, 'attached');
    f.sessions[0].emitStatus('running');
    f.sessions[0].emitStatus('idle');
    assert.equal(f.sessions[0].status, 'idle');
    await watch.return();
    assert.equal(f.sessions[0].status, 'disposed');
    assert.deepEqual(restarted.hub.liveSessions(), []);
  });

  test(`${name}: zero idle bounds both the first attachment and the wait from view to reader`, async t => {
    t.mock.timers.enable({ apis: ['Date', 'setTimeout', 'setInterval'], now: 0 });
    const f = fixture(t, AgentHub, commandOf, { status: 'idle' });
    value(await f.call({ idleMinutes: 0 }));
    await open(f.hub);
    const later = await open(f.hub);
    const watched = f.hub.attach(await open(f.hub), () => {});
    t.mock.timers.tick(14_000);
    assert.ok(f.sessions.every(session => session.status === 'idle'));
    await f.hub.view(later);
    t.mock.timers.tick(1_001);
    assert.equal(f.sessions[0].status, 'disposed');
    assert.equal(f.sessions[1].status, 'idle');
    t.mock.timers.tick(14_000);
    assert.equal(f.sessions[1].status, 'disposed');
    assert.equal(f.sessions[2].status, 'idle');
    watched.detach();
    assert.equal(f.sessions[2].status, 'disposed');
  });

  test(`${name}: zero idle also observes a submit refusal without a backend status event`, async t => {
    const f = fixture(t, AgentHub, commandOf, { status: 'idle' });
    const key = await open(f.hub), watcher = f.hub.attach(key, () => {});
    value(await f.call({ idleMinutes: 0 }));
    const entered = Promise.withResolvers(), prepared = Promise.withResolvers();
    t.after(() => prepared.resolve());
    f.sessions[0].submit = async () => {
      f.sessions[0].status = 'running';
      entered.resolve();
      await prepared.promise;
      // ACP prompt preparation can refuse and restore idle without a status event.
      f.sessions[0].status = 'idle';
      return { accepted: false, reason: 'synthetic preparation failure', dropped: true };
    };
    const submission = f.hub.submit(key, { text: 'fixture', clientMessageId: 'preparation-refusal' });
    await entered.promise;
    watcher.detach();
    assert.equal(f.hub.liveSessions().length, 1);
    prepared.resolve();
    assert.equal((await submission).accepted, false);
    assert.equal(f.sessions[0].status, 'disposed');
    assert.deepEqual(f.hub.liveSessions(), []);
  });

  test(`${name}: a failed settings save does not change the live policy and a later save can succeed`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    assert.equal(value(await f.call()).maxLive, 4);
    rmSync(f.root, { recursive: true });
    writeFileSync(f.root, 'not a directory');
    try {
      assert.equal((await f.call({ maxLive: 1 })).ok, false);
      assert.equal(value(await f.call()).maxLive, 4);
    } finally {
      rmSync(f.root);
      mkdirSync(f.root);
    }
    assert.equal(value(await f.call({ maxLive: 1 })).maxLive, 1);
  });

  test(`${name}: Codex launch budgets are per host, independent and apply only when starting a new process`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    const doc = { project_doc_max_bytes: 131072 }, tools = { tool_output_token_limit: 8192 };
    const first = await open(f.hub);
    assert.deepEqual(f.hosts[0].codexLaunch, {});
    await Promise.all([f.call({ codexLaunch: doc }), f.call({ codexLaunch: tools })]);
    assert.deepEqual(value(await f.call()).codexLaunch, { ...doc, ...tools });
    assert.deepEqual(f.hosts[0].codexLaunch, {});
    await f.hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: first.split('/')[1] } });
    assert.equal(f.hosts.length, 1);
    await open(f.hub);
    assert.deepEqual(f.hosts[1].codexLaunch, { ...doc, ...tools });
    value(await f.call({ maxLive: 6, codexExtendedContext: true }));
    await f.hub.dispose();
    const next = f.restart();
    await open(next.hub);
    assert.deepEqual(f.hosts[2].codexLaunch, { ...doc, ...tools });
    assert.equal(f.hosts[2].codexExtendedContext, true);
    const reset = key => next.call({ codexLaunch: { [key]: null } });
    assert.deepEqual(value(await reset('project_doc_max_bytes')).codexLaunch, tools);
    assert.deepEqual(value(await reset('tool_output_token_limit')).codexLaunch, {});
    assert.deepEqual(f.hosts[2].codexLaunch, { ...doc, ...tools });
    assert.deepEqual(JSON.parse(readFileSync(join(f.root, 'session-settings.json'), 'utf8')).codexLaunch, {});
  });

  test(`${name}: Codex launch fields reject invalid updates atomically and omit untrusted file keys`, async t => {
    const f = fixture(t, AgentHub, commandOf);
    for (const codexLaunch of [null, [], 1, { sandbox: 'danger-full-access' }, { project_doc_max_bytes: 0 },
        { project_doc_max_bytes: '131072' }, { project_doc_max_bytes: 1048577 }, { tool_output_token_limit: true },
        { tool_output_token_limit: 512.5 }, { tool_output_token_limit: 65537 }, { tool_output_token_limit: 511 }]) {
      assert.equal((await f.call({ maxLive: 8, codexLaunch })).error?.code, 'bad-request');
    }
    assert.equal(value(await f.call()).maxLive, 4);
    for (const codexLaunch of [{ project_doc_max_bytes: 1024, tool_output_token_limit: 512 },
        { project_doc_max_bytes: 1048576, tool_output_token_limit: 65536 }]) {
      assert.deepEqual(value(await f.call({ codexLaunch })).codexLaunch, codexLaunch);
    }
    await f.hub.dispose();
    writeFileSync(join(f.root, 'session-settings.json'), JSON.stringify({
      idleMinutes: 20, maxLive: 3, codexLaunch: { project_doc_max_bytes: 68960, tool_output_token_limit: -1, approval_policy: 'never' },
    }));
    const next = f.restart();
    await open(next.hub);
    assert.deepEqual(f.hosts[0].codexLaunch, { project_doc_max_bytes: 68960 });
  });

  test(`${name}: AGY role labels survive updates and newer settings formats stay untouched`, async t => {
    const root = mkdtempSync(join(tmpdir(), 'agy-role-test-'));
    const file = join(root, 'settings.json');
    const hub = new AgentHub({ dataRoot: join(root, 'data'), agySettingsFile: file });
    t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
    const call = msg => runAgentCommand(createAgentCommands(hub), { op: 'agy-settings', ...msg });
    const planner = 'Gemini Neon (High)', executor = 'Claude Sonnet 5.5 (Low)';
    writeFileSync(file, JSON.stringify({ orchestrator: { planner }, theme: 'dark', private: 'HIDDEN' }));
    assert.deepEqual(value(await call({})), { orchestrator: { planner, executor: '' }, useG1Credits: false });
    assert.deepEqual(value(await call({ executor })), { orchestrator: { planner, executor }, useG1Credits: false });
    assert.equal(JSON.parse(readFileSync(file, 'utf8')).private, 'HIDDEN');
    assert.equal((await call({ planner: 'bad\nvalue' })).error?.code, 'bad-request');
    for (const format of [{ orchestrator: 'unknown' }, { orchestrator: { executor: { model: 'x' } } }, { useG1Credits: 'false' }]) {
      const before = JSON.stringify(format);
      writeFileSync(file, before);
      assert.equal((await call({})).error?.code, 'settings-unreadable');
      assert.equal((await call({ executor })).error?.code, 'settings-unreadable');
      assert.equal(readFileSync(file, 'utf8'), before);
    }
  });

  test(`${name}: agy-settings reads defaults, preserves unknown keys, clears fields and rejects invalid or symlinked files`, async t => {
    const root = mkdtempSync(join(tmpdir(), 'agy-settings-test-'));
    const file = join(root, 'settings.json');
    const hub = new AgentHub({ dataRoot: join(root, 'data'), agySettingsFile: file, load: async () => ({
      claudeBackend: { id: 'claude' }, codexBackend: { id: 'codex' }, ACP_PRESETS: [],
    }) });
    t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
    const call = msg => runAgentCommand(createAgentCommands(hub), { op: 'agy-settings', ...msg });

    assert.deepEqual(value(await call({})), { orchestrator: { planner: '', executor: '' }, useG1Credits: false });
    writeFileSync(file, JSON.stringify({ theme: 'dark', mcpServers: { demo: {} }, orchestrator: { extra: 1 } }));
    assert.deepEqual(value(await call({ planner: 'gemini-4-neon-high', executor: 'gemini-helium-medium', useG1Credits: true })), {
      orchestrator: { planner: 'gemini-4-neon-high', executor: 'gemini-helium-medium' }, useG1Credits: true,
    });
    const saved = JSON.parse(readFileSync(file, 'utf8'));
    assert.equal(saved.theme, 'dark');
    assert.deepEqual(saved.mcpServers, { demo: {} });
    assert.equal(saved.orchestrator.extra, 1);

    assert.deepEqual(value(await call({ planner: '' })), {
      orchestrator: { planner: '', executor: 'gemini-helium-medium' }, useG1Credits: true,
    });
    assert.equal((await call({ planner: 'bad model id!' })).error?.code, 'bad-request');
    assert.equal((await call({ useG1Credits: 'yes' })).error?.code, 'bad-request');

    rmSync(file);
    const target = join(root, 'real.json');
    writeFileSync(target, '{}');
    symlinkSync(target, file);
    assert.equal((await call({ useG1Credits: false })).error?.code, 'bad-request');

    rmSync(file);
    writeFileSync(file, '{broken');
    assert.equal((await call({})).error?.code, 'settings-unreadable');
    assert.equal(readFileSync(file, 'utf8'), '{broken');
  });
}
