// Peer ask/reply delivery, including a waiting asker evicted for slot pressure.
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { AgentHub as BridgeHub } from '../bridge/dsh-go-bridge/lib/agents/hub.js';

function fixture(t, Hub, maxLive) {
  const root = mkdtempSync(join(tmpdir(), 'agent-peer-messaging-'));
  const sessions = new Map();
  let next = 0;
  const backend = (id, label) => ({
    id, descriptor: { label }, detect: async () => ({ installed: true, auth: 'ok', version: '1' }),
    async open(target) {
      const listeners = new Set();
      const sessionId = target.kind === 'resume' ? target.sessionId : `s${++next}`;
      const key = `${id}/${sessionId}`;
      let turn = 0;
      const session = {
        ref: { backendId: id, sessionId }, cwd: target.cwd, status: 'idle', capabilities: { native: {} },
        submitted: [], history: async () => [],
        subscribe(listener) { listeners.add(listener); return () => listeners.delete(listener); },
        async submit(input) {
          if (session.status !== 'idle') return { accepted: false, reason: 'busy', dropped: true };
          session.status = 'running';
          session.submitted.push(input.text);
          const batch = [
            { type: 'turn.start', turn: ++turn, origin: 'user', userMessageId: input.clientMessageId },
            { type: 'user.message', id: input.clientMessageId, turn, source: 'user', text: input.text },
            { type: 'session.status', status: 'running' },
          ];
          for (const listener of listeners) listener(batch);
          return { accepted: true };
        },
        finish() {
          if (session.status === 'idle') return;
          session.status = 'idle';
          for (const listener of listeners) listener([{ type: 'turn.end', turn }, { type: 'session.status', status: 'idle' }]);
        },
        cancel: async () => { session.finish(); return { outcome: 'confirmed', stillQueued: [] }; },
        dispose: async () => { session.status = 'disposed'; },
      };
      sessions.set(key, session);
      return session;
    },
  });
  const module = {
    claudeBackend: backend('claude', 'Claude'), codexBackend: backend('codex', 'Codex'),
    ACP_PRESETS: [{ key: 'a', label: 'A' }, { key: 'b', label: 'B' }, { key: 'c', label: 'C' }],
    createAcpBackend: spec => backend(`acp:${spec.key}`, spec.label),
    useClaudeSdkModule() {}, closeAllCodexHubs() {},
  };
  const hub = new Hub({ dataRoot: root, maxLive, load: async () => module, peers: [] });
  t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
  const wait = async (ready, label) => {
    const deadline = Date.now() + 4000;
    while (!ready()) {
      if (Date.now() > deadline) throw new Error(`Timed out waiting for ${label}`);
      await new Promise(resolve => setTimeout(resolve, 5));
    }
  };
  return { hub, sessions, wait, open: agent => hub.peers.open(`acp:${agent}`, root) };
}

async function ask(f, aKey, bKey) {
  const a = f.sessions.get(aKey);
  f.hub.peers.wake(aKey, { ctx: {}, text: 'start A' });
  await f.wait(() => a.submitted.length === 1, 'A start');
  const answer = await f.hub.peers.call(aKey, 'send', { to: bKey, message: 'question', expect_reply: true });
  const id = /(a\d+) is with/.exec(answer)?.[1];
  assert.ok(id, answer);
  await f.wait(() => f.sessions.get(bKey).submitted.length === 1, 'B question');
  return id;
}

for (const [name, Hub] of [['host', AgentHub], ['bridge', BridgeHub]]) {
  test(`${name}: a reply wakes the idle asker with the answer`, async t => {
    const f = fixture(t, Hub, 4);
    const aKey = await f.open('a'), bKey = await f.open('b');
    const id = await ask(f, aKey, bKey);
    f.sessions.get(aKey).finish();
    await f.hub.peers.call(bKey, 'send', { reply_to: id, message: 'answer', expect_reply: false });
    f.sessions.get(bKey).finish();
    await f.wait(() => f.sessions.get(aKey).submitted.some(text => text.includes('answered') && text.includes('answer')), 'asker reply');
    assert.equal(f.sessions.get(aKey).submitted.length, 2);
  });

  test(`${name}: a reply resumes and wakes an asker evicted for slot pressure`, async t => {
    const f = fixture(t, Hub, 2);
    const aKey = await f.open('a'), bKey = await f.open('b');
    const id = await ask(f, aKey, bKey);
    f.sessions.get(aKey).finish();
    await f.open('c');
    assert.equal(f.hub.liveSessions().some(session => session.key === aKey), false, 'waiting asker was evicted');
    await f.hub.peers.call(bKey, 'send', { reply_to: id, message: 'answer', expect_reply: false });
    f.sessions.get(bKey).finish();
    await f.wait(() => f.sessions.get(aKey)?.submitted.some(text => text.includes('answer')) ?? false, 'resumed asker reply');
    assert.equal(f.hub.liveSessions().some(session => session.key === aKey), true);
  });

  test(`${name}: a later report from the answering member wakes the asker again`, async t => {
    const f = fixture(t, Hub, 4);
    const aKey = await f.open('a'), bKey = await f.open('b');
    const id = await ask(f, aKey, bKey);
    const a = f.sessions.get(aKey), b = f.sessions.get(bKey);
    a.finish(); // the asker ends its turn after asking
    await f.wait(() => a.status === 'idle', 'asker idle');

    // The member acknowledges the ask first; this settles it and wakes the asker.
    assert.match(await f.hub.peers.call(bKey, 'send', { reply_to: id, message: 'ack', expect_reply: false }), /is answered, back to/);
    await f.wait(() => a.submitted.some(text => /answered a\d+:\n\nack/.test(text)), 'asker ack wake');
    a.finish();
    await f.wait(() => a.status === 'idle', 'asker idle after ack');

    // Its later completion report uses the same reply_to; it must still reach and wake the asker.
    assert.match(await f.hub.peers.call(bKey, 'send', { reply_to: id, message: 'done: fixed', expect_reply: false }), /is settled; the follow-up went to/);
    await f.wait(() => a.submitted.some(text => /answered a\d+:\n\ndone: fixed/.test(text)), 'asker report wake');
    assert.equal(a.submitted.length, 3);
    a.finish();
    await f.wait(() => a.status === 'idle', 'asker idle after report');

    // A plain note still wakes nobody.
    await f.hub.peers.call(bKey, 'send', { to: aKey, message: 'only a note', expect_reply: false });
    await new Promise(resolve => setTimeout(resolve, 20));
    assert.equal(a.submitted.length, 3);
    b.finish();
  });
}
