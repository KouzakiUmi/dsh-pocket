// Attachment replacement and channel closure must not lose or retain listeners.
import assert from 'node:assert/strict';
import { EventEmitter } from 'node:events';
import { existsSync, mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { serve } from '../agent-host/lib/agents/routes.js';

const tick = () => new Promise(resolve => setImmediate(resolve));

class Socket extends EventEmitter {
  sent = [];
  pending = new Map();
  send(text) {
    const message = JSON.parse(text);
    this.sent.push(message);
    this.pending.get(message.id)?.(message);
    this.pending.delete(message.id);
  }
  request(message) {
    const reply = new Promise(resolve => this.pending.set(message.id, resolve));
    this.emit('message', JSON.stringify(message));
    return reply;
  }
  close() { this.emit('close'); }
}

function fixture(t, { Hub = AgentHub, channel = serve } = {}) {
  const dataRoot = mkdtempSync(join(tmpdir(), 'agent-channel-'));
  const sessions = [];
  const backend = {
    id: 'codex',
    async open(target) {
      const listeners = new Set();
      const session = {
        ref: { backendId: 'codex', sessionId: target.kind === 'resume' ? target.sessionId : `s${sessions.length + 1}` },
        cwd: target.cwd,
        status: 'idle',
        capabilities: { models: { current: () => ({ model: 'm1' }), list: async () => [] } },
        history: async () => [],
        subscribe(listener) { listeners.add(listener); return () => listeners.delete(listener); },
        emit(event) { for (const listener of listeners) listener([event]); },
        async dispose() { session.status = 'disposed'; },
      };
      sessions.push(session);
      return session;
    },
  };
  const hub = new Hub({
    dataRoot,
    maxLive: 1,
    load: async () => ({ claudeBackend: { id: 'claude' }, codexBackend: backend, ACP_PRESETS: [] }),
  });
  t.after(async () => { await hub.dispose(); rmSync(dataRoot, { recursive: true, force: true }); });
  const socket = new Socket();
  channel(socket, hub);
  return { hub, socket, sessions, backend, dataRoot };
}

// Observe the public attachment release, without relying on garbage collection.
function attachments(hub, socket, afterAttach) {
  const attach = hub.attach.bind(hub), records = [];
  hub.attach = (key, listener) => {
    const attached = attach(key, listener);
    const record = { listener, releasedAfter: [] };
    records.push(record);
    afterAttach?.();
    return { ...attached, detach() { record.releasedAfter.push(socket.sent.at(-1)); attached.detach(); } };
  };
  return records;
}

test('repeated attach and live resume keep exactly one event subscription', async t => {
  const { socket, sessions } = fixture(t);
  const opened = await socket.request({ id: 1, op: 'open', backend: 'codex', target: { kind: 'create', cwd: '/w' } });
  const { key, sessionId } = opened.result;
  await socket.request({ id: 2, op: 'attach', key });
  sessions[0].emit({ type: 'turn.start', turn: 1 });
  await socket.request({ id: 3, op: 'open', backend: 'codex', target: { kind: 'resume', sessionId } });
  sessions[0].emit({ type: 'turn.end', turn: 1 });
  assert.deepEqual(socket.sent.filter(m => m.op === 'events').flatMap(m => m.events).map(e => e.type), ['turn.start', 'turn.end']);
  assert.equal(sessions.length, 1);
});

test('detach cancels an attachment still waiting for capabilities', async t => {
  const { hub, socket, sessions } = fixture(t);
  const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
  const entered = Promise.withResolvers();
  const release = Promise.withResolvers();
  sessions[0].capabilities.models.list = () => { entered.resolve(); return release.promise; };
  const pending = socket.request({ id: 1, op: 'attach', key });
  await entered.promise;
  assert.equal((await socket.request({ id: 2, op: 'detach', key })).ok, true);
  release.resolve([]);
  assert.equal((await pending).error?.code, 'attachment-cancelled');
  sessions[0].emit({ type: 'turn.start', turn: 1 });
  assert.equal(socket.sent.filter(m => m.op === 'events').length, 0);
});

test('a newer attach supersedes a pending attach without losing its listener', async t => {
  const { hub, socket, sessions } = fixture(t);
  const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
  const entered = Promise.withResolvers();
  const release = Promise.withResolvers();
  sessions[0].capabilities.models.list = () => { entered.resolve(); return release.promise; };
  const older = socket.request({ id: 1, op: 'attach', key });
  await entered.promise;
  sessions[0].capabilities.models.list = async () => [];
  assert.equal((await socket.request({ id: 2, op: 'attach', key })).ok, true);
  release.resolve([]);
  assert.equal((await older).error?.code, 'attachment-cancelled');
  sessions[0].emit({ type: 'turn.start', turn: 1 });
  assert.equal(socket.sent.filter(m => m.op === 'events').length, 1);
});

function pauseCapabilities(session) {
  const entered = Promise.withResolvers(), release = Promise.withResolvers();
  session.capabilities.models.list = () => { entered.resolve(); return release.promise; };
  return { entered: entered.promise, release: () => release.resolve([]) };
}

function observe(t, { hub, socket }, { watchAgent, createAgentCommands }, carrier, key) {
  let pending, stream;
  if (carrier === 'watch') {
    stream = watchAgent(hub, key);
    pending = stream.next().then(frame => frame.value);
    t.after(() => stream.return());
  } else if (carrier === 'channel') {
    pending = socket.request({ id: 1, op: 'attach', key }).then(reply => {
      if (!reply.ok) throw Object.assign(new Error(reply.error.message), { code: reply.error.code });
      return reply.result;
    });
  } else pending = createAgentCommands(hub).attach({ key });
  return { result: pending.then(view => ({ view }), error => ({ error })), stream };
}

for (const [name, path] of [['host', '../agent-host/lib/agents/'], ['bridge', '../bridge/dsh-go-bridge/lib/agents/']]) {
  const [{ AgentHub: Hub }, { serve: channel }, { watchAgent }, { createAgentCommands }] = await Promise.all(
    ['hub.js', 'routes.js', 'watch.js', 'commands.js'].map(file => import(new URL(path + file, import.meta.url))),
  );
  const implementation = { Hub, channel, watchAgent, createAgentCommands };
  test(name + ' closing while capabilities are pending leaves the live session detached', async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const entered = Promise.withResolvers();
    const release = Promise.withResolvers();
    sessions[0].capabilities.models.list = () => { entered.resolve(); return release.promise; };
    socket.emit('message', JSON.stringify({ id: 1, op: 'attach', key }));
    await entered.promise;
    socket.close();
    const before = socket.sent.length;
    release.resolve([]);
    await tick();
    sessions[0].emit({ type: 'turn.start', turn: 1 });
    assert.equal(socket.sent.length, before, 'neither a late reply nor an event reaches the closed channel');
    await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/other' } });
    assert.equal(sessions[0].status, 'disposed', 'the idle session has no leaked attachment preventing eviction');
  });

  test(name + ' Codex provider change keeps the original read-only until one confirmed fork', async t => {
    const { socket, backend, sessions } = fixture(t, implementation);
    const target = { kind: 'resume', sessionId: 'original', cwd: '/w' };
    const request = { backend: 'codex', target };
    const offer = { ...request, op: 'codex-fork-offer' };
    const originalOpen = backend.open;
    let calls = 0;
    backend.open = async () => {
      throw Object.assign(new Error('private response content'), {
        code: 'codex-provider-mismatch', providerLabel: 'Home proxy',
        expectedProvider: 'internal-provider', providerFingerprint: 'b'.repeat(64),
      });
    };
    backend.forkForCurrentProvider = async (source, host, expected, fingerprint) => {
      calls++;
      assert.deepEqual(source, target);
      assert.equal(host.cwd, '/w');
      assert.equal(expected, 'internal-provider');
      assert.equal(fingerprint, 'b'.repeat(64));
      return {sessionId: 'fresh', cwd: '/w', history: 'private response content'};
    };
    assert.equal((await socket.request({...offer, id: 1})).error.code, 'codex-fork-expired');
    const refused = await socket.request({...request, op: 'open', feed: true, id: 2});
    assert.equal(refused.error.code, 'codex-provider-mismatch');
    assert.equal((await socket.request({...offer, catalogScope: 'previous', id: 20})).error.code, 'codex-fork-expired');
    const first = (await socket.request({...offer, id: 3})).result;
    const confirmed = (await socket.request({...offer, id: 4})).result;
    assert.equal(confirmed.token.length, 36);
    assert.deepEqual(confirmed, {providerLabel: 'Home proxy', token: confirmed.token});
    assert.notEqual(confirmed.token, first.token);
    const copy = { ...request, op: 'codex-fork', token: confirmed.token };
    for (const replacement of [{catalogScope:'previous'}, {backend:'claude'}, {target:{...target, cwd:'/other'}}, {token:first.token},
      {target:{...target, sessionId:'wrong'}}, {target:{kind:'create', cwd:'/w'}}, {token:''}]) {
      assert.equal((await socket.request({...copy, ...replacement, id: 5})).ok, false);
    }
    assert.equal(calls, 0);
    const [result, duplicate] = await Promise.all([6,7].map(id => socket.request({...copy,id})));
    assert.deepEqual(result.result, {sessionId:'fresh',cwd:'/w'});
    assert.equal(duplicate.error.code, 'codex-fork-expired');
    assert.equal(calls, 1);
    assert.equal(sessions.length, 0, 'no automatic session creation, attachment, or send');
    assert.doesNotMatch(JSON.stringify(socket.sent), /private response content|internal-provider/);
    backend.open = originalOpen;
    const opened = await socket.request({...request, id:8, op:'open', feed:true, target:{...target,sessionId:'fresh'}});
    assert.equal(opened.result.sessionId, 'fresh');
  });

  test(name + ' a credential write, invalid result or lost reply cannot replay a Codex copy', async t => {
    const { hub, backend, socket } = fixture(t, implementation);
    const request = { backend:'codex', target:{kind:'resume', sessionId:'old'} };
    const offer = async () => {
      await socket.request({...request, op:'open', id:1});
      const view = (await socket.request({...request, op:'codex-fork-offer', id:2})).result;
      assert.equal(view.providerLabel, 'Codex');
      return {...request, op:'codex-fork', token:view.token, id:3};
    };
    backend.open = async () => {
      throw Object.assign(new Error('private failure'), {
        code:'codex-provider-mismatch', expectedProvider:'private', providerLabel:'https://private.example/key',
        providerFingerprint:'a'.repeat(64),
      });
    };
    let calls = 0;
    backend.forkForCurrentProvider = async () => {
      if (++calls === 1) return {sessionId:'old',cwd:'/w'};
      throw new Error('private failure');
    };
    const stale = await offer();
    // Even a write that fails part way through must invalidate this authorization.
    await hub.useApiKey('codex', 'no-such-key').catch(() => {});
    assert.equal((await socket.request(stale)).error.code, 'codex-fork-expired');
    assert.equal(calls, 0);
    for (const attempt of [1,2]) {
      const copy = await offer();
      assert.equal((await socket.request(copy)).error.code, 'codex-fork-failed');
      assert.equal((await socket.request(copy)).error.code, 'codex-fork-expired');
      assert.equal(calls, attempt);
    }
    assert.doesNotMatch(JSON.stringify(socket.sent), /private/);
  });

  test(name + ' a reopened key rejects late submits before taking or looking up a message id', async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const target = { kind: 'resume', sessionId: 'same', cwd: '/w' };
    const key = await hub.start({ backendId: 'codex', target });
    const old = await hub.view(key);
    const input = { text: 'private', clientMessageId: 'request' };
    const request = { op: 'submit', key, input };
    await hub.close(key);
    assert.equal(await hub.start({ backendId: 'codex', target }), key);
    const { instanceId } = await hub.view(key);
    assert.notEqual(instanceId, old.instanceId);
    const received = [];
    sessions[1].submit = async input => { received.push(input); return { accepted: true }; };
    for (const stale of [old.instanceId, null, '']) {
      assert.equal((await socket.request({ ...request, id: 1, instanceId: stale })).error?.code, 'not-live');
    }
    assert.deepEqual(received, []);
    assert.equal(hub.submission(key, input.clientMessageId, instanceId), null);
    assert.equal((await socket.request({ ...request, id: 2, instanceId })).result.accepted, true);
    assert.equal((await socket.request({ ...request, id: 3, instanceId: old.instanceId })).error?.code, 'not-live');
    // Older clients omit the field. Their retry still uses the current receipt.
    assert.equal((await socket.request({ ...request, id: 4 })).result.accepted, true);
    assert.deepEqual(received, [input]);
  });

  test(name + ' a reopened key checks the instance before writing each file chunk', async t => {
    const { hub, socket, dataRoot } = fixture(t, implementation);
    const cwd = join(dataRoot, 'project');
    const target = { kind: 'resume', sessionId: 'same', cwd };
    const key = await hub.start({ backendId: 'codex', target });
    const old = await hub.view(key);
    await hub.close(key);
    assert.equal(await hub.start({ backendId: 'codex', target }), key);
    const { instanceId } = await hub.view(key);
    const put = (id, text, options) => socket.request({
      id, key, op: 'put-file', name: 'notes.txt', data: Buffer.from(text).toString('base64'), ...options,
    });
    for (const stale of [old.instanceId, null, '']) {
      assert.equal((await put(1, 'private', { instanceId: stale })).error?.code, 'not-live');
    }
    assert.equal(existsSync(join(cwd, '.dsh-go')), false);
    const { upload } = (await put(2, 'start', { instanceId, more: true })).result;
    assert.ok(upload);
    assert.equal((await put(3, 'private', { upload, instanceId: old.instanceId })).error?.code, 'not-live');
    const { path } = (await put(4, 'end', { upload, instanceId })).result;
    assert.equal(readFileSync(path, 'utf8'), 'startend');
    assert.equal(readFileSync((await put(5, 'legacy')).result.path, 'utf8'), 'legacy');
  });

  test(name + ' guarded recovery only resumes the last retired instance in its original folder', async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const { sessionId, instanceId } = await hub.view(key);
    const target = { kind: 'resume', sessionId, cwd: '/w' };
    const request = { op: 'resume-retired', backend: 'codex', feed: true, instanceId, target };
    assert.equal((await socket.request({ ...request, id: 1 })).error.code, 'session-changed');
    await hub.close(key);
    await assert.rejects(watchAgent(hub, key).next(), { code: 'not-live', isDSHRemoteError: true });
    for (const change of [
      { target: { kind: 'create', cwd: '/w' } }, { target: { ...target, cwd: '' } },
      { instanceId: '' }, { feed: false },
    ]) assert.equal((await socket.request({ ...request, id: 2, ...change })).error.code, 'bad-request');
    for (const change of [
      { target: { ...target, cwd: '/elsewhere' } }, { target: { ...target, sessionId: 'unknown' } },
      { instanceId: 'older' }, { backend: 'claude' },
    ]) assert.equal((await socket.request({ ...request, id: 3, ...change })).error.code, 'session-changed');
    assert.equal(sessions.length, 1);
    const [first, duplicate] = await Promise.all([4, 5].map(id => socket.request({ ...request, id })));
    assert.equal(first.result.key, key);
    assert.equal(first.result.cwd, target.cwd);
    assert.notEqual(first.result.instanceId, instanceId);
    assert.equal(duplicate.error.code, 'session-changed');
    assert.equal((await hub.view(key)).instanceId, first.result.instanceId);
    await hub.close(key);
    assert.equal((await socket.request({ ...request, id: 6 })).error.code, 'session-changed');
    assert.equal(sessions.length, 2);
  });

  test(name + ' a retired resume rejects a CLI fallback or a credential change during load', async t => {
    const { hub, socket, sessions, backend } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const { sessionId, instanceId } = await hub.view(key);
    await hub.close(key);
    const target = { kind: 'resume', sessionId, cwd: '/w' };
    const request = { op: 'resume-retired', backend: 'codex', feed: true, instanceId, target };
    const open = backend.open;
    backend.open = async input => {
      assert.deepEqual(input, target);
      return open({ ...input, sessionId: 'fallback' });
    };
    assert.equal((await socket.request({ ...request, id: 1 })).error.code, 'session-changed');
    assert.equal(sessions[1].status, 'disposed');
    await assert.rejects(hub.view('codex/fallback'), { code: 'not-live' });
    const entered = Promise.withResolvers(), release = Promise.withResolvers();
    backend.open = async input => {
      const session = await open(input);
      session.history = () => { entered.resolve(); return release.promise; };
      return session;
    };
    const pending = socket.request({ ...request, id: 2 });
    await entered.promise;
    // The fake backend has no key store. Even a partially failed key change
    // must invalidate the in-flight recovery, just as it invalidates catalogs.
    await hub.useApiKey('codex', 'missing').catch(() => {});
    release.resolve([]);
    assert.equal((await pending).error.code, 'catalog-stale');
    assert.equal(sessions[2].status, 'disposed');
    await assert.rejects(hub.view(key), { code: 'not-live' });
  });
  test(name + ' socket and watch replay a single large Unicode tool result without splitting characters', async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const text = '测🚀"\\\n'.repeat(400000);
    sessions[0].emit({ type: 'tool.result', callId: 'tool1', text });
    const original = hub.attach(key, () => {});
    original.detach();
    const stream = watchAgent(hub, key, [], true);
    t.after(() => stream.return());
    const head = (await stream.next()).value;
    assert.equal(head.replayMore, true);
    const reply = await socket.request({ id: 2, op: 'attach', key, replayChunks: true });
    assert.equal(reply.ok, true);
    assert.equal(reply.result.replayMore, true);
    assert.deepEqual(reply.result.events, head.events);
    const restored = [...head.events];
    let buffer = '';
    for (const item of socket.sent.filter(row => row.op === 'events')) {
      assert.deepEqual((await stream.next()).value, item);
      assert.equal(item.instanceId, original.instanceId);
      assert.equal(item.key, key);
      assert.ok(Buffer.byteLength(JSON.stringify(item)) <= 512 * 1024);
      const fragment = item.replayFragment;
      if (fragment) {
        assert.equal(fragment.offset, buffer.length);
        assert.ok(fragment.text.isWellFormed());
        buffer += fragment.text;
        if (fragment.done) { restored.push(JSON.parse(buffer)); buffer = ''; }
      } else restored.push(...item.events);
    }
    assert.equal(socket.sent.at(-1).replayMore, false);
    assert.equal(buffer, '');
    assert.deepEqual(restored, JSON.parse(JSON.stringify(original.events)));
    assert.equal(restored.find(event => event.type === 'tool.result').text.length, text.length);
    sessions[0].emit({ type: 'turn.start', turn: 42 });
    assert.equal((await stream.next()).value.events[0].turn, 42);
    assert.equal(socket.sent.at(-1).events[0].turn, 42);
    socket.close();
  });
  for (const carrier of ['watch', 'channel', 'unary']) {
    test(`${name} ${carrier} rejects an attachment whose session was replaced during capability discovery`, async t => {
      const f = fixture(t, implementation);
      const key = await f.hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
      const gate = pauseCapabilities(f.sessions[0]);
      const observation = observe(t, f, implementation, carrier, key);
      await gate.entered;
      await f.hub.close(key);
      assert.equal(await f.hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: 's1', cwd: '/w' } }), key);
      gate.release();
      const { error } = await observation.result;
      assert.equal(error?.code, 'not-live', 'a retired session must not lend its capabilities to the replacement');
      assert.equal(f.sessions.length, 2, 'the observer does not reopen the session');
    });

    test(`${name} ${carrier} attaches with capabilities and events of the same live session`, async t => {
      const f = fixture(t, implementation);
      const key = await f.hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
      const gate = pauseCapabilities(f.sessions[0]);
      const observation = observe(t, f, implementation, carrier, key);
      await gate.entered;
      f.sessions[0].emit({ type: 'notice', text: 'during capabilities' });
      gate.release();
      const { view, error } = await observation.result;
      assert.equal(error, undefined);
      assert.deepEqual(view.events.map(event => event.type), ['notice']);
      assert.equal(view.capabilities.models.current, 'm1');
      if (carrier !== 'unary') {
        f.sessions[0].emit({ type: 'notice', text: 'after attachment' });
        const delta = carrier === 'watch' ? (await observation.stream.next()).value : f.socket.sent.find(frame => frame.op === 'events');
        assert.equal(delta.events[0].text, 'after attachment');
      }
    });
  }

  test(`${name} a prepared attachment checks its session when the caller finally attaches`, async t => {
    const f = fixture(t, implementation);
    const key = await f.hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const attach = await f.hub.prepareAttachment(key);
    await f.hub.close(key);
    assert.equal(await f.hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: 's1', cwd: '/w' } }), key);
    assert.throws(() => attach(() => {}), { code: 'not-live' });
    await f.hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/other' } });
    assert.equal(f.sessions[1].status, 'disposed', 'a rejected attachment leaves no listener on the replacement');
  });

  test(`${name} a delayed close cannot cancel a replacement attachment or its session`, async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const old = (await hub.view(key)).instanceId;
    await hub.close(key);
    await hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: 's1', cwd: '/w' } });
    const gate = pauseCapabilities(sessions[1]);
    const pending = socket.request({ id: 1, op: 'attach', key });
    await gate.entered;
    const rejected = await socket.request({ id: 2, op: 'close', key, instanceId: old });
    gate.release();
    assert.equal(rejected.error?.code, 'not-live');
    const attached = await pending;
    assert.equal(attached.ok, true);
    sessions[1].emit({ type: 'notice', text: 'replacement' });
    assert.equal(socket.sent.at(-1).events[0].text, 'replacement');
    const closed = await socket.request({ id: 3, op: 'close', key, instanceId: attached.result.instanceId });
    assert.equal(closed.ok, true);
    assert.equal(sessions[1].status, 'disposed');
  });

  test(`${name} close on the attached channel reports the terminal before restart`, async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const records = attachments(hub, socket);
    const opened = await socket.request({ id: 1, op: 'open', backend: 'codex', target: { kind: 'create', cwd: '/w' } });
    const { key, sessionId, instanceId } = opened.result;
    const closed = await socket.request({ id: 2, op: 'close', key });
    assert.equal(closed.ok, true);
    assert.deepEqual(socket.sent.slice(-2).map(m => m.op ?? 'reply'), ['closed', 'reply']);
    assert.equal(socket.sent.at(-2).key, key);
    assert.deepEqual(records[0].releasedAfter.map(m => m.op), ['closed']);
    const resumed = await socket.request({ id: 3, op: 'open', backend: 'codex', target: { kind: 'resume', sessionId } });
    assert.equal(resumed.result.key, key);
    assert.notEqual(resumed.result.instanceId, instanceId);
    sessions[1].emit({ type: 'notice', text: 'resumed' });
    assert.equal(socket.sent.at(-1).instanceId, resumed.result.instanceId);
  });

  test(`${name} a failed close on an attached channel keeps the observer`, async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    await socket.request({ id: 1, op: 'attach', key });
    const close = hub.close;
    hub.close = async () => { throw new Error('fixture close refused'); };
    try {
      assert.equal((await socket.request({ id: 2, op: 'close', key })).ok, false);
      sessions[0].emit({ type: 'notice', text: 'still attached' });
      assert.equal(socket.sent.at(-1).events?.[0].text, 'still attached');
    } finally { hub.close = close; }
  });

  test(`${name} a terminal releases its attachment, and a new attachment at the same key still gets events`, async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const records = attachments(hub, socket);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    await socket.request({ id: 1, op: 'attach', key });
    await hub.close(key); // Another observer closes the session; this channel stays open.
    assert.deepEqual(records[0].releasedAfter.map(m => m.op), ['closed']);
    await hub.start({ backendId: 'codex', target: { kind: 'resume', sessionId: 's1', cwd: '/w' } });
    const second = await socket.request({ id: 2, op: 'attach', key });
    sessions[1].emit({ type: 'notice', level: 'info', text: 'replacement event' });
    assert.equal(socket.sent.at(-1).instanceId, second.result.instanceId);
    assert.deepEqual(records.map(record => record.releasedAfter.length), [1, 0], 'reattaching does not release the old attachment again');
  });

  test(`${name} a terminal held before the snapshot is delivered in order and then releases its attachment`, async t => {
    const { hub, socket, sessions } = fixture(t, implementation);
    const key = await hub.start({ backendId: 'codex', target: { kind: 'create', cwd: '/w' } });
    const records = attachments(hub, socket, () => queueMicrotask(() => {
      sessions[0].emit({ type: 'notice', level: 'info', text: 'last event' });
      sessions[0].status = 'disposed';
      sessions[0].emit({ type: 'session.status', status: 'disposed' });
    }));
    const reply = await socket.request({ id: 1, op: 'attach', key });
    assert.equal(reply.ok, true, 'a held terminal does not cancel the preceding snapshot');
    assert.deepEqual(socket.sent.map(m => m.op ?? 'reply'), ['ready', 'reply', 'events', 'events', 'closed']);
    assert.deepEqual(socket.sent.filter(m => m.op === 'events').flatMap(m => m.events).map(event => event.type), ['notice', 'session.status']);
    assert.deepEqual(records[0].releasedAfter.map(m => m.op), ['closed']);
    await socket.request({ id: 2, op: 'detach', key });
    socket.close();
    assert.equal(records[0].releasedAfter.length, 1, 'later channel cleanup does not release the terminal attachment again');
  });
}
