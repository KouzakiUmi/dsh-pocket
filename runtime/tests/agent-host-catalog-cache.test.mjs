// Cached catalog replies belong to their requesting channel; query lifetime
// belongs to the hub. No real agent, account or network service.
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { mkdirSync, mkdtempSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { setImmediate as turn, setTimeout as delay } from 'node:timers/promises';
import { fileURLToPath, pathToFileURL } from 'node:url';

const pending = () => Promise.withResolvers();
const row = id => ({ id, title: { text: id }, cwd: '/fixture' });
const ids = reply => { assert.equal(reply.ok, true, JSON.stringify(reply.error)); return reply.result.sessions.map(item => item.id); };
const notices = socket => socket.sent.filter(frame => frame.op === 'sessions');
async function early(promise) {
  let result;
  promise.then(value => { result = value; });
  await turn();
  assert.notEqual(result, undefined, 'a cache hit must not await its refresh');
  return result;
}
async function until(check) {
  for (let i = 0; i < 250; i++) { const result = check(); if (result) return result; await delay(5); }
  assert.fail('fixture did not reach its observation point');
}

class Socket extends EventEmitter {
  sent = [];
  waiting = new Map();
  nextId = 0;
  send(text) {
    const frame = JSON.parse(text);
    this.sent.push(frame);
    if (this.waiting.has(frame.id)) { this.waiting.get(frame.id)(frame); this.waiting.delete(frame.id); }
    return true;
  }
  close() { this.emit('close'); }
  request(fields) {
    const id = ++this.nextId;
    const result = new Promise(resolve => this.waiting.set(id, resolve));
    this.emit('message', JSON.stringify({ id, ...fields }));
    return result;
  }
}

for (const [name, path] of [['host', '../agent-host/'], ['bridge', '../bridge/dsh-go-bridge/']]) {
  const [{ AgentHub, agyWorkspace }, { serve }, { createAgentCommands, runAgentCommand }, vendor] = await Promise.all([
    import(new URL(`${path}lib/agents/hub.js`, import.meta.url)),
    import(new URL(`${path}lib/agents/routes.js`, import.meta.url)),
    import(new URL(`${path}lib/agents/commands.js`, import.meta.url)),
    import(new URL(`${path}lib/vendor/agent-backends/agent-backends.mjs`, import.meta.url)),
  ]);
  function fixture(t, { presets = [], createAcpBackend, maxLive } = {}) {
    const root = mkdtempSync(join(tmpdir(), 'catalog-cache-'));
    const savedPiDir = process.env.PI_CODING_AGENT_DIR;
    process.env.PI_CODING_AGENT_DIR = join(root, 'pi');
    const calls = [], plans = [], gates = [], sockets = [], tokens = new Map();
    const backends = new Map();
    let label = 'old';
    const backend = id => {
      const value = { id, descriptor: { label: id }, catalog: { list(options) {
        calls.push({ backend: id, ...options });
        return plans.length ? plans.shift().promise : Promise.resolve([row(`${label}:${id}:${options.cwd ?? '*'}`)]);
      } } };
      backends.set(id, value);
      return value;
    };
    const store = { read: key => tokens.get(key), write: (key, value) => tokens.set(key, value), erase: key => tokens.delete(key) };
    const hub = new AgentHub({ dataRoot: root, maxLive, load: async () => ({ ...vendor,
      claudeBackend: backend('claude'), codexBackend: backend('codex'), ACP_PRESETS: presets,
      createAcpBackend: createAcpBackend ?? (spec => backend(`acp:${spec.key}`)),
      fileChannelTokens: () => store,
    }) });
    const connect = () => { const socket = new Socket(); sockets.push(socket); serve(socket, hub); return socket; };
    const hold = () => { const gate = pending(); gates.push(gate); plans.push(gate); return gate; };
    t.after(async () => {
      for (const socket of sockets) socket.close();
      for (const gate of gates) gate.resolve([]);
      await hub.dispose();
      if (savedPiDir === undefined) delete process.env.PI_CODING_AGENT_DIR;
      else process.env.PI_CODING_AGENT_DIR = savedPiDir;
      rmSync(root, { recursive: true, force: true });
    });
    return { root, hub, connect, hold, calls, backends, store, setLabel: value => { label = value; },
      pauseCatalog(id) {
        const backend = backends.get(id), catalog = backend.catalog;
        backend.catalog = undefined;
        return () => { backend.catalog = catalog; };
      },
    };
  }
  const request = (socket, fields = {}) => socket.request({ op: 'sessions', backend: 'codex', ...fields });

  test(`${name}: agy decodes a drive URI once and keeps literal path components intact`, async t => {
    assert.equal(await agyWorkspace('/d%3A/Team%20A/%E5%89%8D%E7%AB%AF+a', 'win32'), 'D:\\Team A\\前端+a');
    assert.equal(await agyWorkspace('/D:/one%2520two', 'win32'), 'D:\\one%20two');
    assert.equal(await agyWorkspace('/D%3a/a%2Fb/%2E%2E/a%5Cb', 'win32'), 'D:\\a%2Fb\\%2E%2E\\a%5Cb');
    assert.equal(await agyWorkspace('D:\\one%20two', 'win32'), 'D:\\one%20two');
    assert.equal(await agyWorkspace('/other/one%20two', 'win32'), '/other/one%20two');
    if (process.platform === 'win32') return;
    const { root } = fixture(t);
    const raw = join(root, 'source%20tree'), decoded = join(root, 'source tree');
    mkdirSync(decoded);
    assert.equal(await agyWorkspace(raw), decoded);
    mkdirSync(raw);
    assert.equal(await agyWorkspace(raw), raw, 'an existing literal POSIX directory wins');
  });

  test(`${name}: an agy resume resolves its catalog URI without evicting a chat for a missing directory`, async t => {
    const backendId = 'acp:agy';
    const f = fixture(t, { maxLive: 1, presets: [{ key: 'agy', label: 'AGY', command: process.execPath, args: [] }] });
    const catalogScope = (await f.hub.list({ only: [] })).find(item => item.id === backendId).catalogScope;
    const directory = join(f.root, 'Team + 中文');
    const raw = pathToFileURL(directory).pathname.replace(/^\/([A-Z]):\//i, '/$1%3A/');
    mkdirSync(directory);
    const backend = f.backends.get(backendId);
    backend.catalog.list = async () => [{ ...row('one'), cwd: raw }];
    const entries = await f.hub.sessions(backendId, { catalogScope });
    assert.equal(entries[0].cwd, directory);
    let opened = 0, disposed = 0;
    backend.open = async target => {
      opened++;
      assert.equal(target.cwd, directory);
      return { ref: { backendId, sessionId: target.sessionId }, cwd: target.cwd, status: 'idle',
        capabilities: {}, history: async () => [], subscribe: () => () => {}, dispose: async () => { disposed++; } };
    };
    const resume = (sessionId, cwd, scope = catalogScope) => f.hub.start({ backendId, catalogScope: scope,
      target: { kind: 'resume', sessionId, cwd } });
    const first = await resume('one', raw);
    assert.equal(await resume('one', raw), first, 'tapping an old cached row joins the existing instance');
    await assert.rejects(resume('one', raw, 'old-account'), { code: 'catalog-stale' });
    await assert.rejects(resume('gone', raw + '/missing'), { code: 'cwd-unavailable' });
    assert.equal(opened, 1);
    assert.equal(disposed, 0);
    assert.deepEqual(f.hub.liveSessions().map(item => item.key), [first]);
  });

  test(`${name}: only the current account and route may list, open or mutate the selected catalog`, async t => {
    const f = fixture(t), socket = f.connect();
    const read = async () => Object.fromEntries((await f.hub.list({ only: [] })).map(r => [r.id, r.catalogScope]));
    const initial = await read();
    assert.match(initial.codex, /^[0-9a-f-]{36}$/);
    assert.notEqual(initial.claude, initial.codex);
    f.backends.get('codex').detect = async () => ({ installed: true });
    await f.hub.list({ only: ['codex'], refresh: true });
    assert.deepEqual(await read(), initial);
    const saved = await f.hub.saveChannel({ name: 'Fixture', endpoints: { responses: 'https://example.invalid/v1' },
      models: ['fixture'], key: 'synthetic-key' });
    assert.deepEqual(await read(), initial);
    await f.hub.useChannel(saved.channel.id, 'codex', true);
    const selected = await read();
    assert.notEqual(selected.codex, initial.codex);
    assert.equal(selected.claude, initial.claude);
    const preview = { op: 'preview', backend: 'codex', sessionId: 'old' };
    let reads = 0;
    f.backends.get('codex').catalog.preview = async () => {
      reads++;
      return { events: [{ type: 'notice', text: 'current account' }] };
    };
    for (const fields of [
      { op: 'sessions' }, { op: 'sessions', cached: true },
      preview,
      { op: 'open', target: { kind: 'resume', sessionId: 'old', cwd: '/fixture' } },
      { op: 'session-rename', sessionId: 'old', title: 'No' },
      { op: 'session-archive', sessionId: 'old' }, { op: 'session-delete', sessionId: 'old' },
    ]) {
      const result = await socket.request({ ...fields, backend: 'codex', catalogScope: initial.codex });
      assert.equal(result.error?.code, 'catalog-stale', JSON.stringify(result));
    }
    assert.equal(f.calls.length, 0);
    assert.equal((await socket.request({ ...preview, catalogScope: null })).error?.code, 'bad-request');
    assert.equal(reads, 0, 'a stale row never touches the new account even if it has the same session id');
    assert.equal((await socket.request({ ...preview, catalogScope: selected.codex })).result.events[0].text, 'current account');
    assert.equal(reads, 1);
    assert.deepEqual(ids(await request(socket, { catalogScope: selected.codex })), ['old:codex:*']);
    await f.hub.saveChannel({ channelId: saved.channel.id, name: 'Fixture',
      endpoints: { responses: 'https://example.invalid/v1' }, models: ['fixture'], key: 'replacement-key' });
    const replaced = await read();
    assert.notEqual(replaced.codex, selected.codex);
    assert.equal(replaced.claude, initial.claude);
    assert.equal((await request(socket, { catalogScope: null })).error?.code, 'bad-request');
    assert.deepEqual(f.hub.liveSessions(), []);
  });

  test(`${name}: ordinary resume checks the resolved directory, live instance and an account switch during open`, async t => {
    const f = fixture(t), socket = f.connect();
    const scope = async () => (await f.hub.list({ only: [] })).find(r => r.id === 'codex').catalogScope;
    const catalogScope = await scope();
    const entered = pending(), finish = pending();
    let calls = 0, disposed = 0;
    f.backends.get('codex').open = async target => {
      calls++;
      if (calls === 2) { entered.resolve(); await finish.promise; }
      return {
        ref: { backendId: 'codex', sessionId: target.sessionId }, cwd: '/right', status: 'idle',
        capabilities: {}, history: async () => [], subscribe: () => () => {}, dispose: async () => { disposed++; },
      };
    };
    const resume = (cwd, extra) => socket.request({ op: 'open', backend: 'codex', feed: true, catalogScope,
      target: { kind: 'resume', sessionId: 'existing', cwd }, ...extra });
    assert.equal((await resume('/wrong')).error?.code, 'session-changed');
    assert.equal(disposed, 1);
    const opening = resume('/right');
    await entered.promise;
    try {
      await f.hub.saveApiKey('codex', { name: 'Fixture', baseUrl: 'https://example.invalid/v1', key: 'synthetic-key' });
    } finally { finish.resolve(); }
    assert.equal((await opening).error?.code, 'catalog-stale');
    assert.equal(disposed, 2);
    assert.deepEqual(f.hub.liveSessions(), []);
    const current = { catalogScope: await scope() };
    assert.notEqual(current.catalogScope, catalogScope);
    assert.equal((await resume('/right', current)).ok, true);
    assert.equal((await resume('/wrong', current)).error?.code, 'session-changed');
    assert.equal((await resume('/right', { ...current, instanceId: 'other' })).error?.code, 'session-changed');
    const running = f.hub.liveSessions().find(it => it.key === 'codex/existing');
    assert.equal(running.catalogScope, current.catalogScope);
    await f.hub.useApiKey('codex', null);
    const next = await scope();
    assert.notEqual(next, running.catalogScope);
    assert.equal((await resume('/right', { catalogScope: next })).error?.code, 'session-account-in-use');
    assert.equal((await socket.request({ op: 'session-rename', backend: 'codex', sessionId: 'existing',
      title: 'Wrong owner', cwd: '/right', instanceId: running.instanceId, catalogScope: next })).error?.code, 'session-changed');
    const retained = f.hub.liveSessions().find(it => it.key === 'codex/existing');
    assert.equal(retained.instanceId, running.instanceId);
    assert.equal(retained.catalogScope, running.catalogScope);
    assert.equal(calls, 3);
    assert.equal(disposed, 2);
    await f.hub.close(retained.key);
    const retired = { op: 'resume-retired', backend: 'codex', feed: true, instanceId: retained.instanceId,
      target: { kind: 'resume', sessionId: 'existing', cwd: '/right' } };
    assert.equal((await socket.request({ ...retired, catalogScope: null })).error?.code, 'bad-request');
    assert.equal((await socket.request({ ...retired, ...current })).error?.code, 'catalog-stale');
    assert.equal((await socket.request({ ...retired, catalogScope: next })).error?.code, 'session-changed');
    assert.equal((await socket.request(retired)).error?.code, 'session-changed');
    assert.equal(calls, 3);
  });

  test(`${name}: a cached miss shares one read, then a hit replies before a fast refresh push`, async t => {
    const f = fixture(t), socket = f.connect(), cold = f.hold();
    const first = request(socket, { cached: true }), second = request(socket, { cached: true });
    await until(() => f.calls.length);
    await turn();
    assert.equal(f.calls.length, 1);
    cold.resolve([row('seed')]);
    assert.deepEqual(ids(await first), ['seed']);
    assert.deepEqual(ids(await second), ['seed']);
    assert.deepEqual(notices(socket), []);
    const before = socket.sent.length;
    f.setLabel('fresh');
    assert.deepEqual(ids(await request(socket, { cached: true })), ['seed']);
    await until(() => notices(socket).length === 1);
    assert.deepEqual(socket.sent.slice(before).map(frame => frame.op ?? 'reply'), ['reply', 'sessions']);
    assert.deepEqual(notices(socket)[0], { op: 'sessions', backend: 'codex', cwd: null,
      sessions: [{ id: 'fresh:codex:*', title: 'fresh:codex:*', cwd: '/fixture' }] });
  });

  test(`${name}: a held refresh is shared and channel close releases only that observer`, async t => {
    const f = fixture(t), one = f.connect(), two = f.connect();
    await request(one);
    const refresh = f.hold();
    assert.deepEqual(ids(await early(request(one, { cached: true }))), ['old:codex:*']);
    assert.deepEqual(ids(await early(request(two, { cached: true }))), ['old:codex:*']);
    assert.equal(f.calls.length, 2);
    const beforeClose = one.sent.length;
    one.close();
    refresh.resolve([row('updated')]);
    await until(() => notices(two).length === 1);
    assert.equal(one.sent.length, beforeClose);
    assert.deepEqual(notices(two)[0].sessions.map(item => item.id), ['updated']);
  });

  test(`${name}: refresh failure preserves the successful cache and scopes stay separate`, async t => {
    const f = fixture(t), socket = f.connect();
    for (const fields of [{}, { cwd: '/a' }, { backend: 'claude', cwd: '/a' }]) await request(socket, fields);
    const failed = f.hold();
    assert.deepEqual(ids(await early(request(socket, { cached: true, cwd: '/a' }))), ['old:codex:/a']);
    failed.reject(new Error('synthetic catalog failure'));
    await turn();
    assert.deepEqual(notices(socket), []);
    f.setLabel('new');
    const later = f.hold();
    assert.deepEqual(ids(await early(request(socket, { cached: true, cwd: '/a' }))), ['old:codex:/a']);
    later.resolve([row('new-a')]);
    await until(() => notices(socket).length === 1);
    const all = f.hold();
    assert.deepEqual(ids(await early(request(socket, { cached: true, cwd: '' }))), ['old:codex:*']);
    all.resolve([row('new-all')]);
    await until(() => notices(socket).length === 2);
    assert.equal(notices(socket)[1].cwd, null);
    assert.deepEqual(ids(await request(socket, { backend: 'claude', cwd: '/a', cached: true })), ['old:claude:/a']);
    await until(() => notices(socket).length === 3);
    assert.equal(notices(socket)[2].cwd, '/a');
  });

  test(`${name}: a temporarily absent catalog preserves its cached scope until a later request can refresh`, async t => {
    const f = fixture(t), socket = f.connect();
    await request(socket, { cwd: '/a' });
    await request(socket, { backend: 'claude', cwd: '/a' });
    const restore = f.pauseCatalog('codex');
    assert.equal((await request(socket, { cwd: '/a' })).error?.code, 'catalog-unavailable');
    assert.equal((await request(socket, { cwd: '/other' })).error?.code, 'catalog-unavailable');
    assert.deepEqual(ids(await request(socket, { cwd: '/a', cached: true })), ['old:codex:/a']);
    assert.deepEqual(ids(await request(socket, { cwd: '/other', cached: true })), []);
    assert.equal(f.calls.length, 2);
    assert.deepEqual(notices(socket), []);
    f.setLabel('current');
    restore();
    await turn();
    assert.equal(f.calls.length, 2, 'catalog recovery alone does not schedule a retry');
    assert.deepEqual(ids(await request(socket, { cwd: '/a', cached: true })), ['old:codex:/a']);
    await until(() => notices(socket).length === 1);
    assert.deepEqual(notices(socket)[0].sessions.map(item => item.id), ['current:codex:/a']);
    assert.equal(f.calls.length, 3);
    const empty = f.hold();
    empty.resolve([]);
    assert.deepEqual(ids(await request(socket, { cwd: '/a' })), []);
    assert.deepEqual(ids(await request(socket, { cwd: '/a', cached: true })), []);
  });

  test(`${name}: a late refresh cannot replace a later successful current read`, async t => {
    const f = fixture(t), socket = f.connect();
    await request(socket);
    const stale = f.hold();
    assert.deepEqual(ids(await early(request(socket, { cached: true }))), ['old:codex:*']);
    f.setLabel('current');
    assert.deepEqual(ids(await request(socket)), ['current:codex:*']);
    stale.resolve([row('stale')]);
    await until(() => notices(socket).length === 1);
    assert.deepEqual(notices(socket)[0].sessions.map(item => item.id), ['current:codex:*']);
    const check = f.hold();
    assert.deepEqual(ids(await early(request(socket, { cached: true }))), ['current:codex:*']);
    check.resolve([]);
  });

  test(`${name}: key changes invalidate old cache and late refresh ownership`, async t => {
    const f = fixture(t), socket = f.connect();
    await request(socket);
    const old = f.hold();
    assert.deepEqual(ids(await early(request(socket, { cached: true }))), ['old:codex:*']);
    await f.hub.saveApiKey('codex', { name: 'Fixture', baseUrl: 'https://example.invalid/v1', key: 'synthetic-key' });
    const fresh = f.hold();
    const first = request(socket, { cached: true });
    await until(() => f.calls.length === 3);
    old.resolve([row('old-source')]);
    await turn();
    assert.deepEqual(notices(socket), []);
    const second = request(socket, { cached: true });
    await turn();
    assert.equal(f.calls.length, 3, 'old cleanup cannot erase the newer in-flight read');
    fresh.resolve([row('new-source')]);
    assert.deepEqual(ids(await first), ['new-source']);
    assert.deepEqual(ids(await second), ['new-source']);
  });

  test(`${name}: direct and coalesced cold reads cannot return sessions or errors from a replaced API key`, async t => {
    const f = fixture(t), socket = f.connect();
    for (const change of [
      { op: 'api-key-save', name: 'Fixture', baseUrl: 'https://example.invalid/v1', key: 'synthetic-key' },
      { op: 'api-key-use', keyId: null },
      { op: 'api-key-use', keyId: 'fixture' },
      { op: 'api-key-remove', keyId: 'fixture' },
    ]) {
      const before = f.calls.length;
      const direct = f.hold(), cold = f.hold();
      const previous = [request(socket), request(socket, { cached: true }), request(socket, { cached: true })];
      await until(() => f.calls.length === before + 2);
      assert.equal((await socket.request({ ...change, backend: 'codex' })).ok, true);
      direct.resolve([row('previous')]);
      cold.reject(Object.assign(new Error('previous route failed'), { code: 'unsupported' }));
      for (const reply of await Promise.all(previous)) {
        assert.equal(reply.error?.code, 'catalog-stale');
        assert.equal(reply.result, undefined);
      }
    }
    f.setLabel('current');
    assert.deepEqual(ids(await request(socket, { cached: true })), ['current:codex:*']);
  });

  test(`${name}: restartLive includes an opening resume and does not close the next resume`, async t => {
    const f = fixture(t), entered = pending(), release = pending();
    const saved = await f.hub.saveChannel({ name: 'Fixture', transport: 'direct',
      endpoints: { responses: 'https://example.invalid/v1' }, models: ['fixture'], key: 'synthetic-key' });
    const calls = [], disposed = [];
    f.backends.get('codex').open = async target => {
      const index = calls.push(target.kind);
      entered.resolve();
      await release.promise;
      return {
        ref: { backendId: 'codex', sessionId: target.sessionId }, cwd: process.cwd(), status: 'idle',
        capabilities: {}, history: async () => [], subscribe: () => () => {}, dispose: async () => { disposed.push(index); },
      };
    };
    const resume = () => f.hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: 'existing', cwd: process.cwd() } });
    const before = resume();
    await entered.promise;
    const switching = f.hub.useChannel(saved.channel.id, 'codex', true, { restartLive: true });
    const after = resume();
    release.resolve();
    const [oldKey, result, key] = await Promise.all([before, switching, after]);
    assert.equal(oldKey, key);
    assert.equal(result.closedLive, 1);
    assert.deepEqual(disposed, [1]);
    assert.deepEqual(calls, ['resume', 'resume']);
    assert.deepEqual(f.hub.liveSessions().map(live => live.key), [key]);
  });

  test(`${name}: switching channels rejects a pending old session list and preview, and permits a fresh read`, async t => {
    const f = fixture(t), socket = f.connect();
    const saved = await socket.request({ op: 'channel-save', name: 'Fixture',
      endpoints: { responses: 'https://example.invalid/v1' }, models: ['fixture'], key: 'synthetic-key' });
    assert.equal(saved.ok, true, JSON.stringify(saved.error));
    const old = f.hold(), preview = pending(), entered = pending();
    f.backends.get('codex').catalog.preview = () => { entered.resolve(); return preview.promise; };
    const before = request(socket, { cached: true });
    const history = socket.request({ op: 'preview', backend: 'codex', sessionId: 'previous' });
    await until(() => f.calls.length);
    await entered.promise;
    const switched = await socket.request({ op: 'channel-use', channelId: saved.result.channel.id, backend: 'codex', on: true });
    assert.equal(switched.ok, true, JSON.stringify(switched.error));
    f.setLabel('current');
    assert.deepEqual(ids(await request(socket)), ['current:codex:*']);
    old.resolve([row('previous')]);
    preview.resolve({ events: [{ type: 'notice', text: 'previous' }], hasEarlier: false });
    assert.equal((await before).error?.code, 'catalog-stale');
    assert.equal((await history).error?.code, 'catalog-stale');
    assert.deepEqual(ids(await request(socket, { cached: true })), ['current:codex:*']);
  });

  test(`${name}: a partially failed key removal still retires in-flight reads`, async t => {
    const f = fixture(t), socket = f.connect();
    await f.hub.saveApiKey('codex', { name: 'Fixture', baseUrl: 'https://example.invalid/v1', key: 'synthetic-key' });
    const old = f.hold(), before = request(socket);
    await until(() => f.calls.length);
    f.store.erase = () => { throw new Error('fixture store failed'); };
    await assert.rejects(f.hub.removeApiKey('codex', 'fixture'), /fixture store failed/);
    old.resolve([row('previous')]);
    assert.equal((await before).error?.code, 'catalog-stale');
    assert.equal((await f.hub.list({ only: [] })).find(item => item.id === 'codex').apiKey, undefined);
  });

  test(`${name}: a slow probe of another agent cannot return the previous channel for the unchecked row`, async t => {
    const f = fixture(t), socket = f.connect();
    const saved = await socket.request({ op: 'channel-save', name: 'Fixture',
      endpoints: { responses: 'https://example.invalid/v1' }, models: ['fixture'], key: 'synthetic-key' });
    const entered = pending(), finish = pending();
    f.backends.get('claude').detect = async () => {
      entered.resolve();
      await finish.promise;
      return { installed: true };
    };
    const listing = f.hub.list({ only: ['claude'] });
    await entered.promise;
    try {
      await f.hub.useChannel(saved.result.channel.id, 'codex', true);
    } finally { finish.resolve(); }
    const rows = await listing;
    assert.equal(rows.find(item => item.id === 'claude').installed, true);
    const codex = rows.find(item => item.id === 'codex');
    assert.equal(codex.apiKey?.name, 'Fixture');
    assert.equal(codex.activeChannel?.host, 'example.invalid');
    assert.equal(codex.unknown, true);
  });

  test(`${name}: a direct read waiting on detection cannot adopt a new credential scope`, async t => {
    const f = fixture(t), socket = f.connect();
    await f.hub.list({ only: [] });
    const restore = f.pauseCatalog('codex'), entered = pending(), finish = pending();
    f.backends.get('codex').detect = async () => {
      entered.resolve();
      await finish.promise;
      restore();
      return { installed: true };
    };
    const listing = f.hub.list({ only: ['codex'] });
    await entered.promise;
    const before = request(socket);
    await turn();
    try {
      await f.hub.saveApiKey('codex', { name: 'Fixture', baseUrl: 'https://example.invalid/v1', key: 'synthetic-key' });
    } finally { finish.resolve(); }
    const codex = (await listing).find(item => item.id === 'codex');
    assert.equal(codex.unknown, true, 'a previous route cannot establish detection for the current account');
    assert.equal(codex.apiKey?.name, 'Fixture');
    assert.equal((await before).error?.code, 'catalog-stale');
    assert.equal(f.calls.length, 0);
    f.setLabel('current');
    assert.deepEqual(ids(await request(socket)), ['current:codex:*']);
  });

  test(`${name}: in-session login invalidates direct reads without invalidating unrelated agents`, async t => {
    const f = fixture(t), socket = f.connect();
    await request(socket);
    f.backends.get('codex').open = async () => ({
      ref: { backendId: 'codex', sessionId: 'auth' }, cwd: '/fixture', status: 'idle',
      capabilities: { auth: { login: async () => {} } },
      history: async () => [], subscribe: () => () => {}, dispose: async () => {},
    });
    const key = await f.hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/fixture' } });
    const old = f.hold(), other = f.hold();
    const previous = request(socket), unrelated = request(socket, { backend: 'claude' });
    await until(() => f.calls.length === 3);
    assert.equal((await socket.request({ op: 'auth', key, action: 'login' })).ok, true);
    old.resolve([row('previous')]);
    other.resolve([row('unrelated')]);
    assert.equal((await previous).error?.code, 'catalog-stale');
    assert.deepEqual(ids(await unrelated), ['unrelated']);
    f.setLabel('current');
    assert.deepEqual(ids(await request(socket, { cached: true })), ['current:codex:*']);
  });

  test(`${name}: Qwen catalog after a channel change uses matching launch arguments and environment without session/new`, async t => {
    // Use the real vendored catalog and Pocket's env proxy. Only initialize/list are permitted.
    const peer = `
      const rl = require('node:readline').createInterface({input:process.stdin});
      rl.on('line', line => {
        const {method,id} = JSON.parse(line);
        const arg = name => process.argv.includes(name) ? process.argv[process.argv.indexOf(name)+1] : 'none';
        const sessionId = [process.env.QWEN_MODEL || 'none', arg('--model'), arg('--auth-type')].join(':');
        const result = method === 'initialize'
          ? {protocolVersion:1,agentCapabilities:{sessionCapabilities:{list:{}}}}
          : method === 'session/list' ? {sessions:[{sessionId,cwd:process.cwd()}]} : undefined;
        console.log(JSON.stringify({jsonrpc:'2.0',id,...(result ? {result} : {error:{code:-32601,message:method}})}));
      });`;
    const backend = 'acp:qwen';
    const f = fixture(t, { presets: [{ key: 'qwen', label: 'Qwen', command: process.execPath,
      args: ['-e', peer, '--'], env: { QWEN_MODEL: 'none' } }], createAcpBackend: vendor.createAcpBackend });
    const socket = f.connect();
    for (const model of ['first', 'second']) {
      const saved = await f.hub.saveChannel({ name: model, endpoints: { openai: 'https://example.invalid/v1' },
        key: 'fixture-only-qwen-00000000', models: [model], transport: 'direct' });
      await f.hub.useChannel(saved.channel.id, backend, true);
      if (model === 'first') await f.hub.list({ only: [backend] });
      assert.deepEqual(ids(await request(socket, { backend, cached: true })), [`${model}:${model}:openai`]);
    }
    await f.hub.useChannel('second', backend, false);
    assert.deepEqual(ids(await request(socket, { backend })), ['none:none:none']);
    assert.deepEqual(f.hub.liveSessions(), []);
  });

  test(`${name}: Pi all-folders listing ignores the idle session cwd without opening a chat`, { timeout: 10000 }, async t => {
    // pi-acp falls back to lastSessionCwd when cwd is absent on session/list.
    const peer = `
      let lastSessionCwd;
      const here = process.cwd();
      const rows = [{sessionId:'one',cwd:here},{sessionId:'two',cwd:require('node:path').join(here,'other')}];
      require('node:readline').createInterface({input:process.stdin}).on('line', line => {
        const {method,id,params} = JSON.parse(line);
        const answer = result => console.log(JSON.stringify({jsonrpc:'2.0',id,result}));
        if (method === 'initialize') return answer({protocolVersion:1,
          agentCapabilities:{loadSession:true,sessionCapabilities:{list:{}}}});
        if (method === 'session/load') { lastSessionCwd = params.cwd; return answer({}); }
        if (method !== 'session/list') process.exit(3);
        const cwd = params.cwd ?? lastSessionCwd;
        answer({sessions:rows.filter(row => !cwd || row.cwd === cwd)
          .map(row => ({...row,title:lastSessionCwd ? 'idle' : 'reader'}))});
      });`;
    const backend = 'acp:pi';
    const f = fixture(t, { presets: [{ key: 'pi', label: 'Pi', command: process.execPath, args: ['-e', peer] }],
      createAcpBackend: vendor.createAcpBackend });
    const socket = f.connect();
    const key = await f.hub.start({ backendId: backend, target: { kind: 'resume', sessionId: 'one', cwd: f.root } });
    const scoped = await request(socket, { backend, cwd: join(f.root, 'other') });
    assert.deepEqual(ids(scoped), ['two']);
    assert.equal(scoped.result.sessions[0].title, 'idle');
    assert.deepEqual(ids(await request(socket, { backend })), ['one', 'two']);
    assert.deepEqual(f.hub.liveSessions().map(item => item.key), [key]);
  });

  test(`${name}: same-env ACP login retires the old listing connection and shares the next probe`, async t => {
    const peer = `
      let loaded = false;
      const rl = require('node:readline').createInterface({input:process.stdin});
      rl.on('line', line => {
        const {method,id} = JSON.parse(line);
        const answer = result => console.log(JSON.stringify({jsonrpc:'2.0',id,result}));
        if (method === 'initialize') return answer({protocolVersion:1,
          agentCapabilities:{loadSession:true,sessionCapabilities:{list:{}}}});
        if (method === 'session/load') { loaded = true; return answer({}); }
        if (method === 'session/list') return answer({sessions:[{sessionId:loaded?'old':'fresh',cwd:process.cwd()}]});
        console.log(JSON.stringify({jsonrpc:'2.0',id,error:{code:-32601,message:method}}));
      });`;
    const backend = 'acp:fixture', entered = pending(), release = pending();
    let probes = 0, opens = 0;
    const f = fixture(t, { presets: [{ key: 'fixture', label: 'ACP', command: process.execPath, args: ['-e', peer] }],
      createAcpBackend(spec) {
        const agent = vendor.createAcpBackend(spec);
        const { detect, open } = agent;
        agent.detect = async host => { probes++; entered.resolve(); await release.promise; return detect(host); };
        agent.open = async (...args) => {
          opens++;
          const session = await open(...args);
          session.capabilities.auth = { login: async () => {} };
          return session;
        };
        return agent;
      } });
    const socket = f.connect();
    const key = await f.hub.start({ backendId: backend, target: { kind: 'resume', sessionId: 'old', cwd: process.cwd() } });
    assert.deepEqual(ids(await request(socket, { backend })), ['old']);
    await f.hub.auth(key, 'login');
    const probing = f.hub.list({ only: [backend] });
    await entered.promise;
    const reading = request(socket, { backend, cached: true });
    await turn();
    release.resolve();
    await probing;
    assert.deepEqual(ids(await reading), ['fresh']);
    assert.equal(probes, 1);
    assert.equal(opens, 1);
    assert.deepEqual(f.hub.liveSessions().map(item => item.key), [key]);
  });

  test(`${name}: the saved catalog never borrows a prompting ACP child for direct or cached reads`, { timeout: 10000 }, async t => {
    const peer = `
      let loaded = false, pending;
      const rl = require('node:readline').createInterface({input:process.stdin});
      rl.on('line', line => {
        const {method,id} = JSON.parse(line);
        const reply = (id, result) => console.log(JSON.stringify({jsonrpc:'2.0',id,result}));
        if (method === 'initialize') return reply(id,{protocolVersion:1,
          agentCapabilities:{loadSession:true,sessionCapabilities:{list:{}}}});
        if (method === 'session/load') { loaded = true; return reply(id,{}); }
        if (method === 'session/prompt') { pending = id; return; }
        if (method === 'session/cancel') { reply(pending,{stopReason:'cancelled'}); pending = undefined; return; }
        if (method === 'session/list' && !pending)
          return reply(id,{sessions:[{sessionId:loaded?'idle':'isolated',cwd:process.cwd()}]});
        console.log(JSON.stringify({jsonrpc:'2.0',id,error:{code:-32001,message:'busy during prompt'}}));
      });`;
    let readers = 0;
    const backend = 'acp:fixture', f = fixture(t, {
      presets: [{ key: 'fixture', label: 'ACP', command: process.execPath, args: ['-e', peer] }],
      createAcpBackend(spec) { readers++; return vendor.createAcpBackend(spec); },
    });
    const socket = f.connect();
    const key = await f.hub.start({ backendId: backend, target: { kind: 'resume', sessionId: 'old', cwd: process.cwd() } });
    assert.deepEqual(ids(await request(socket, { backend })), ['idle']);
    assert.equal((await f.hub.submit(key, { text: 'held', clientMessageId: 'prompt' })).accepted, true);
    assert.deepEqual(ids(await request(socket, { backend })), ['idle']);
    assert.deepEqual(ids(await request(socket, { backend, cached: true })), ['idle']);
    assert.equal(readers, 1);
    const cold = { backend, cwd: process.cwd() };
    for (const reply of await Promise.all([request(socket, cold), request(socket, { ...cold, cached: true })])) {
      assert.deepEqual(ids(reply), ['isolated']);
    }
    assert.deepEqual(ids(await request(socket, cold)), ['isolated']);
    assert.equal(readers, 2);
    assert.deepEqual(notices(socket), []);
    const live = f.hub.liveSessions().find(item => item.key === key);
    assert.equal(live.status, 'running');
    await f.hub.cancel(key, 'user', { instanceId: live.instanceId, turnToken: live.activeTurn.turnToken });
    await until(() => f.hub.liveSessions().find(item => item.key === key)?.status === 'idle');
    assert.deepEqual(ids(await request(socket, { ...cold, cached: true })), ['idle']);
  });

  test(`${name}: removing a custom backend prevents a late refresh notification`, async t => {
    const f = fixture(t), socket = f.connect();
    const custom = await f.hub.addCustomAgent({ label: 'Fixture', command: 'never-run', args: [] });
    await request(socket, { backend: custom.id });
    const old = f.hold();
    await early(request(socket, { backend: custom.id, cached: true }));
    await f.hub.removeCustomAgent(custom.id);
    old.resolve([row('removed-source')]);
    await turn();
    assert.deepEqual(notices(socket), []);
    assert.equal((await request(socket, { backend: custom.id, cached: true })).error.code, 'unknown-backend');
  });

  test(`${name}: unary commands keep current-read behavior even with a cached field`, async t => {
    const f = fixture(t), socket = f.connect();
    await request(socket);
    f.setLabel('current');
    const commands = createAgentCommands(f.hub);
    assert.deepEqual(ids(await runAgentCommand(commands, { op: 'sessions', backend: 'codex', cached: true })), ['current:codex:*']);
    f.setLabel('later');
    assert.deepEqual(ids(await runAgentCommand(commands, { op: 'sessions', backend: 'codex', cached: true })), ['later:codex:*']);
    assert.deepEqual(notices(socket), []);
  });

  test(`${name}: disposal waits for a background ACP refresh and suppresses its notification`, { timeout: 15000 }, async t => {
    const root = mkdtempSync(join(tmpdir(), 'catalog-background-')), records = join(root, 'records');
    mkdirSync(records);
    const hub = new AgentHub({ dataRoot: join(root, 'data'), load: async () => ({ ...vendor,
      claudeBackend: { id: 'claude', descriptor: { label: 'Claude' }, detect: async () => ({ installed: false }) },
      codexBackend: { id: 'codex', descriptor: { label: 'Codex' }, detect: async () => ({ installed: false }) },
      ACP_PRESETS: [{ key: 'catalog-fixture', label: 'Fixture', command: process.execPath,
        args: [fileURLToPath(new URL('./fixtures/agent-host-catalog.cjs', import.meta.url)), records] }],
    }) });
    const rows = () => readdirSync(records).filter(name => /^\d+\.(initialize|listing)\.json$/.test(name)).map(name => JSON.parse(readFileSync(join(records, name), 'utf8')));
    const release = pid => {
      const file = join(records, `${pid}.release.json`);
      writeFileSync(file + '.tmp', '{}'); renameSync(file + '.tmp', file);
    };
    const socket = new Socket(); serve(socket, hub);
    t.after(async () => {
      for (const record of rows()) if (record.phase === 'listing') release(record.pid);
      socket.close(); await hub.dispose(); rmSync(root, { recursive: true, force: true });
    });
    await hub.list();
    const first = request(socket, { backend: 'acp:catalog-fixture', cwd: root });
    const warm = await until(() => rows().find(record => record.phase === 'listing'));
    release(warm.pid); assert.deepEqual(ids(await first), []);
    const hit = request(socket, { backend: 'acp:catalog-fixture', cwd: root, cached: true });
    const refreshing = await until(() => rows().find(record => record.phase === 'listing' && record.pid !== warm.pid));
    assert.deepEqual(ids(await early(hit)), []);
    let closed = false;
    const disposal = hub.dispose().then(() => { closed = true; });
    await turn(); assert.equal(closed, false);
    release(refreshing.pid);
    await disposal;
    assert.throws(() => process.kill(refreshing.pid, 0), { code: 'ESRCH' });
    assert.deepEqual(notices(socket), []);
  });
}
