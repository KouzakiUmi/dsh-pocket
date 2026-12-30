// The hub's queue for ACP agents, which take one prompt at a time: input sent
// while a turn runs waits in the hub and runs after it, announced with the
// same pending.changed events Claude and Codex emit for their own queues.
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { AgentHub as HostHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands as hostCommands, runAgentCommand as hostRun } from '../agent-host/lib/agents/commands.js';
import { AgentHub as BridgeHub } from '../bridge/dsh-go-bridge/lib/agents/hub.js';
import { createAgentCommands as bridgeCommands, runAgentCommand as bridgeRun } from '../bridge/dsh-go-bridge/lib/agents/commands.js';

const tick = () => new Promise(resolve => setImmediate(resolve));
const ok = reply => { assert.equal(reply.ok, true, JSON.stringify(reply.error)); return reply.result; };

/** Behaves like the ACP adapter: one prompt at a time, no steering. */
function acpSession(backendId, sessionId, cwd) {
  const listeners = new Set();
  let turn = 0;
  const session = {
    ref: { backendId, sessionId }, cwd, status: 'idle', capabilities: {}, submitted: [], refuse: undefined,
    history: async () => [],
    subscribe(listener) { listeners.add(listener); return () => listeners.delete(listener); },
    emit(batch) { for (const listener of listeners) listener(batch); },
    async submit(input, placement) {
      session.submitted.push(input.text);
      if (session.refuse) {
        const refusal = session.refuse;
        session.refuse = undefined;
        if (refusal === 'throw') throw new Error('connection lost');
        return refusal;
      }
      if (session.status !== 'idle' || placement === 'steer') return { accepted: false, reason: 'busy', dropped: true };
      session.status = 'running';
      await null;
      turn += 1;
      session.emit([
        { type: 'turn.start', turn, origin: 'user', userMessageId: input.clientMessageId },
        { type: 'user.message', id: input.clientMessageId, turn, source: 'user', text: input.text },
        { type: 'session.status', status: 'running' },
      ]);
      return { accepted: true };
    },
    finish() {
      session.status = 'idle';
      session.emit([{ type: 'turn.end', turn }, { type: 'session.status', status: 'idle' }]);
    },
    exit() {
      session.status = 'disposed';
      session.emit([{ type: 'session.status', status: 'disposed' }]);
    },
    cancel: async () => ({ stillQueued: [], outcome: 'confirmed' }),
    async dispose() { session.status = 'disposed'; },
  };
  return session;
}

/** A native backend: it queues for itself, so the hub hands everything on. */
function nativeSession(backendId, sessionId, cwd) {
  const session = {
    ref: { backendId, sessionId }, cwd, status: 'running', capabilities: {}, submitted: [],
    history: async () => [],
    subscribe: () => () => {},
    async submit(input, placement) { session.submitted.push([input.text, placement]); return { accepted: true }; },
    cancel: async () => ({ stillQueued: [], outcome: 'confirmed' }),
    async dispose() { session.status = 'disposed'; },
  };
  return session;
}

function fixture(t, Hub, commands, run, peers) {
  const root = mkdtempSync(join(tmpdir(), 'agent-acp-queue-'));
  const sessions = new Map();
  let opened = 0;
  const backend = (id, make) => ({ id, descriptor: { label: id }, detect: async () => ({ installed: true }), async open() {
    const session = make(id, `s${++opened}`, root);
    sessions.set(`${id}/${session.ref.sessionId}`, session);
    return session;
  } });
  const hub = new Hub({ dataRoot: root, maxLive: 8, peers, load: async () => ({
    claudeBackend: backend('claude', nativeSession), codexBackend: backend('codex', nativeSession),
    ACP_PRESETS: [{ key: 'fake' }], createAcpBackend: spec => backend(`acp:${spec.key}`, acpSession),
  }) });
  const ops = commands(hub);
  t.after(async () => { await hub.dispose(); rmSync(root, { recursive: true, force: true }); });
  const call = message => run(ops, message);
  return {
    hub, sessions, call,
    async open(backendId = 'acp:fake') {
      const key = await hub.start({ backendId, target: { kind: 'create', cwd: root } });
      const seen = [];
      const view = hub.attach(key, message => { if (message.op === 'events') seen.push(...message.events); else seen.push(message); });
      return { key, session: sessions.get(key), seen, view, pending: () => seen.filter(event => event.type === 'pending.changed') };
    },
    submit: (key, text, placement = 'followup') => call({ op: 'submit', key, placement, input: { text, clientMessageId: text } }),
  };
}

const items = (...ids) => ids.map(id => ({ id, text: id, placement: 'followup' }));

// A reconnect, a read-only lookup and a duplicate request must agree after each
// transition, even though the initial promise already acknowledged the queue.
async function checkReceipt(f, key, id, state, result, placement = 'followup') {
  const replay = f.hub.attach(key, () => {});
  replay.detach();
  const receipt = ok(await f.call({ op: 'submission', key, clientMessageId: id, instanceId: replay.instanceId }));
  assert.equal(receipt.state, state);
  assert.equal(receipt.placement, placement);
  assert.deepEqual(receipt.result, result);
  assert.deepEqual(replay.submissions.filter(item => item.clientMessageId === id), [receipt]);
  assert.deepEqual(replay.events.findLast(item => item.type === 'input.delivery' && item.clientMessageId === id), receipt);
  const duplicate = await f.submit(key, id, placement);
  if (state === 'unknown') {
    assert.equal(receipt.error.code, 'submission-unknown');
    assert.equal(duplicate.error.code, 'submission-unknown');
  } else {
    assert.equal(receipt.error, undefined);
    assert.deepEqual(ok(duplicate), result);
  }
}

for (const [name, Hub, commands, run] of [['host', HostHub, hostCommands, hostRun], ['bridge', BridgeHub, bridgeCommands, bridgeRun]]) {
  test(`${name}: only a still waiting ACP input in the addressed instance can be withdrawn`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, pending } = await f.open();
    const instanceId = f.hub.liveSessions()[0].instanceId;
    const request = { op: 'withdraw-input', key, instanceId, clientMessageId: 'b' };
    assert.equal(ok(await f.call({ op: 'capabilities', key })).withdrawQueued, true);
    for (const id of ['a', 'b', 'c']) ok(await f.submit(key, id));
    assert.equal((await f.call({ ...request, instanceId: 'expired' })).error.code, 'not-live');
    assert.equal((await f.call({ ...request, instanceId: undefined })).error.code, 'bad-request');
    assert.equal((await f.call({ ...request, clientMessageId: 'a' })).error.code, 'not-pending');
    assert.equal(ok(await f.call({ ...request, op: 'submission' })).state, 'accepted');
    const receipt = ok(await f.call(request));
    assert.equal(receipt.state, 'withdrawn');
    assert.equal(receipt.clientMessageId, 'b');
    assert.deepEqual(ok(await f.call(request)), receipt);
    assert.deepEqual(ok(await f.call({ ...request, op: 'submission' })), receipt);
    assert.equal(ok(await f.submit(key, 'b')).accepted, false);
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: items('c'), discarded: ['b'] });
    session.finish();
    const late = await f.call({ ...request, clientMessageId: 'c' });
    assert.equal(late.error.code, 'not-pending');
    assert.deepEqual(session.submitted, ['a', 'c']);
  });

  test(`${name}: input sent while an ACP turn runs waits, then runs after it in order`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, seen, pending } = await f.open();
    assert.equal(ok(await f.call({ op: 'capabilities', key })).queues, true);
    assert.deepEqual(ok(await f.submit(key, 'a', 'turn')), { accepted: true });
    assert.deepEqual(ok(await f.submit(key, 'b')), { accepted: true, queued: true });
    assert.deepEqual(ok(await f.submit(key, 'c', 'steer')), { accepted: true, queued: true });
    assert.deepEqual(session.submitted, ['a']);
    assert.deepEqual(pending(), [
      { type: 'pending.changed', items: items('b') },
      { type: 'pending.changed', items: items('b', 'c') },
    ]);
    await checkReceipt(f, key, 'b', 'accepted', { accepted: true, queued: true });

    session.finish();
    assert.deepEqual(session.submitted, ['a', 'b']);
    await tick();
    // Claimed as its user row appears, just before it.
    const claimedB = seen.findIndex(event => event.type === 'pending.changed' && event.claimed?.[0] === 'b');
    assert.deepEqual(seen[claimedB], { type: 'pending.changed', items: items('c'), claimed: ['b'] });
    assert.equal(seen[claimedB + 1].type, 'user.message');
    assert.equal(seen[claimedB + 1].id, 'b');
    await checkReceipt(f, key, 'b', 'accepted', { accepted: true });
    assert.deepEqual(seen.filter(event => event.type === 'input.delivery' && event.clientMessageId === 'b')
      .map(event => event.result?.queued), [undefined, true, undefined]);

    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a', 'b', 'c']);
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: [], claimed: ['c'] });
    await checkReceipt(f, key, 'c', 'accepted', { accepted: true }, 'steer');
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a', 'b', 'c']);
    // Idle and nothing waiting: a follow-up is simply the next turn, a steer too.
    assert.deepEqual(ok(await f.submit(key, 'd', 'steer')), { accepted: true });
    assert.deepEqual(session.submitted, ['a', 'b', 'c', 'd']);
  });

  test(`${name}: a waiting input the agent refuses is dropped, one of unknown fate discarded, and the queue goes on`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, pending } = await f.open();
    await f.submit(key, 'a', 'turn');
    for (const text of ['b', 'c', 'd']) await f.submit(key, text);
    session.refuse = { accepted: false, reason: 'busy', dropped: true };
    session.finish();
    await tick();
    assert.deepEqual(pending().find(event => event.dropped), { type: 'pending.changed', items: items('c', 'd'), dropped: ['b'] });
    await checkReceipt(f, key, 'b', 'refused', { accepted: false, reason: 'busy', dropped: true });
    // Nothing is sent again: the next one runs instead.
    assert.deepEqual(session.submitted, ['a', 'b', 'c']);
    // An exception does not prove d never ran: it is not held for sending again.
    session.refuse = 'throw';
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a', 'b', 'c', 'd']);
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: [], discarded: ['d'] });
    await checkReceipt(f, key, 'd', 'unknown');
    // Only the exact top-level echo confirms a later delivery.
    session.emit([{ type: 'user.message', id: 'other', text: 'd' },
      { type: 'user.message', id: 'd', parentCallId: 'child', text: 'd' }]);
    await checkReceipt(f, key, 'd', 'unknown');
    session.emit([{ type: 'user.message', id: 'd', text: 'd' }]);
    await checkReceipt(f, key, 'd', 'accepted', { accepted: true });
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a', 'b', 'c', 'd']);
  });

  // Upstream 5f6509746f: stale interrupts must not discard the current turn's follow-ups.
  test(`${name}: a stale interrupt leaves the new turn and its queue untouched`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, pending } = await f.open();
    await f.submit(key, 'old', 'turn');
    const { instanceId, activeTurn } = f.hub.liveSessions()[0];
    session.finish();
    await f.submit(key, 'current', 'turn');
    await f.submit(key, 'queued');
    const target = { instanceId, turnToken: activeTurn.turnToken };
    assert.equal(ok(await f.call({ op: 'cancel', key, target, cause: 'interrupt' })).outcome, 'skipped');
    assert.deepEqual(pending().at(-1).items, items('queued'));
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['old', 'current', 'queued']);
  });

  test(`${name}: queue observers see the reserved interrupt even when the turn ends before dispatch`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, seen } = await f.open();
    await f.submit(key, 'running', 'turn');
    await f.submit(key, 'queued');
    const { instanceId, activeTurn } = f.hub.liveSessions()[0];
    const target = { instanceId, turnToken: activeTurn.turnToken };
    let nested, calls = 0;
    session.cancel = async () => { calls++; return { outcome: 'confirmed' }; };
    const observer = f.hub.attach(key, message => {
      if (!message.events?.some(event => event.discarded?.includes('queued'))) return;
      assert.throws(() => f.hub.cancel(key, 'user', target), { code: 'cancel-conflict' });
      nested = f.hub.cancel(key, 'interrupt', target);
      session.finish();
    });
    const first = f.hub.cancel(key, 'interrupt', target);
    observer.detach();
    assert.equal(nested, first);
    assert.equal((await first).outcome, 'skipped');
    assert.equal(seen.filter(event => event.type === 'turn.cancel.request').length, 1);
    assert.equal(calls, 0);
    assert.deepEqual(session.submitted, ['running']);
  });

  test(`${name}: a user stop keeps the queue for the next turn; an interrupt discards it`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, pending } = await f.open();
    await f.submit(key, 'a', 'turn');
    await f.submit(key, 'b');
    await tick();
    const target = { instanceId: f.hub.liveSessions()[0].instanceId, turnToken: f.hub.liveSessions()[0].activeTurn.turnToken };
    const receipt = ok(await f.call({ op: 'cancel', key, target }));
    assert.equal(receipt.outcome, 'confirmed');
    assert.deepEqual(receipt.stillQueued, ['b']);
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a', 'b']);

    await f.submit(key, 'c');
    const next = { instanceId: target.instanceId, turnToken: f.hub.liveSessions()[0].activeTurn.turnToken };
    assert.deepEqual(ok(await f.call({ op: 'cancel', key, target: next, cause: 'interrupt' })).stillQueued, []);
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: [], discarded: ['c'] });
    await checkReceipt(f, key, 'c', 'refused', { accepted: false, dropped: true, reason: 'interrupted before delivery' });
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a', 'b']);
  });

  test(`${name}: non-definitive drain responses never allow a second dispatch`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session } = await f.open();
    for (const id of ['a', 'b', 'c', 'd']) await f.submit(key, id);
    const replies = [{ accepted: false }, {}, { accepted: true, dropped: true }];
    session.submit = async input => {
      session.submitted.push(input.text);
      return replies.shift();
    };
    session.finish();
    await tick();
    for (const id of ['b', 'c', 'd']) await checkReceipt(f, key, id, 'unknown');
    assert.deepEqual(session.submitted, ['a', 'b', 'c', 'd']);
  });

  test(`${name}: an immediate withdrawal wins before the original queue reply settles`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, view } = await f.open();
    await f.submit(key, 'a', 'turn');
    const witness = f.hub.attach(key, batch => {
      if (batch.events?.some(event => event.type === 'pending.changed' && event.items.some(item => item.id === 'b'))) {
        queueMicrotask(() => f.hub.withdrawQueued(key, view.instanceId, 'b'));
      }
    });
    const result = { accepted: false, dropped: true, reason: 'withdrawn' };
    assert.deepEqual(ok(await f.submit(key, 'b')), result);
    witness.detach();
    await checkReceipt(f, key, 'b', 'withdrawn', result);
    session.finish();
    await tick();
    assert.deepEqual(session.submitted, ['a']);
  });

  test(`${name}: an exact claim outranks a lost drain response, a positive response can precede its echo`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, view, pending } = await f.open();
    for (const id of ['a', 'b', 'c']) await f.submit(key, id);
    const ready = Promise.withResolvers();
    session.submit = async input => {
      session.status = 'running';
      session.submitted.push(input.text);
      return input.text === 'b' ? ready.promise : { accepted: true };
    };
    session.finish();
    assert.equal((await f.call({ op: 'withdraw-input', key, instanceId: view.instanceId, clientMessageId: 'b' })).error.code, 'not-pending');
    session.emit([{ type: 'user.message', id: 'b', text: 'b' }]);
    ready.reject(new Error('lost after claim'));
    await tick();
    await checkReceipt(f, key, 'b', 'accepted', { accepted: true });
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: items('c'), claimed: ['b'] });
    session.finish();
    await tick();
    await checkReceipt(f, key, 'c', 'accepted', { accepted: true });
    session.emit([{ type: 'user.message', id: 'c', text: 'c' }]);
    assert.equal(pending().filter(event => event.claimed?.includes('c')).length, 1);
    assert.deepEqual(session.submitted, ['a', 'b', 'c']);
  });

  test(`${name}: exit while draining distinguishes the uncertain head from never-started inputs`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, seen, pending } = await f.open();
    for (const id of ['a', 'b', 'c']) await f.submit(key, id);
    const ready = Promise.withResolvers();
    session.submit = async () => ready.promise;
    session.finish();
    session.exit();
    ready.resolve({ accepted: true });
    await tick();
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: [], discarded: ['b'], dropped: ['c'] });
    const receipt = id => seen.findLast(event => event.type === 'input.delivery' && event.clientMessageId === id);
    assert.equal(receipt('b').state, 'unknown');
    assert.equal(receipt('b').result, undefined);
    assert.equal(receipt('c').state, 'refused');
    assert.equal(receipt('c').result.dropped, true);
  });

  test(`${name}: halting a peer turn discards ACP input queued behind its bash command`, async t => {
    const f = fixture(t, Hub, commands, run, []);
    const { key, session, seen, pending } = await f.open();
    const ctx = {};
    const causes = [];
    session.cancel = async cause => {
      causes.push(cause);
      session.finish();
      return { stillQueued: [], outcome: 'confirmed' };
    };
    f.hub.peers.wake(key, { ctx, text: 'bash: sleep 30' });
    await tick();
    assert.deepEqual(session.submitted, ['bash: sleep 30']);
    // A user instruction arriving during the long command waits in the ACP hub queue.
    assert.deepEqual(ok(await f.submit(key, 'new instruction')), { accepted: true, queued: true });
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: items('new instruction') });

    f.hub.peers.halt(key, ctx);
    await tick();
    await tick();
    assert.deepEqual(causes, ['interrupt']);
    assert.deepEqual(session.submitted, ['bash: sleep 30'], 'the queued instruction must not run after halt');
    assert.deepEqual(pending().at(-1), { type: 'pending.changed', items: [], discarded: ['new instruction'] });
    assert.ok(seen.some(event => event.type === 'turn.end'));
  });

  test(`${name}: a late attach sees the queue; closing forgets it, an agent exit drops it`, async t => {
    const f = fixture(t, Hub, commands, run);
    const first = await f.open();
    await f.submit(first.key, 'a', 'turn');
    await f.submit(first.key, 'b');
    const late = f.hub.attach(first.key, () => {});
    assert.deepEqual(late.events.filter(event => event.type === 'pending.changed').at(-1), { type: 'pending.changed', items: items('b') });
    late.detach();
    await f.hub.close(first.key);
    assert.deepEqual(first.session.submitted, ['a']);

    const second = await f.open();
    await f.submit(second.key, 'c', 'turn');
    await f.submit(second.key, 'd');
    second.session.exit();
    assert.deepEqual(second.pending().at(-1), { type: 'pending.changed', items: [], dropped: ['d'] });
    assert.deepEqual(second.seen.at(-1), { op: 'closed', key: second.key, reason: 'ended' });
    assert.deepEqual(second.session.submitted, ['c']);
  });

  test(`${name}: waiting input waits out an unsettled cancel, and an idle session holding it is not reaped`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key, session, view } = await f.open();
    await f.submit(key, 'a', 'turn');
    await f.submit(key, 'b');
    await tick();
    const answer = Promise.withResolvers();
    session.cancel = () => answer.promise;
    const live = f.hub.liveSessions()[0];
    const target = { instanceId: live.instanceId, turnToken: live.activeTurn.turnToken };
    const cancelling = f.call({ op: 'cancel', key, target });
    assert.equal((await f.call({ op: 'cancel', key, cause: 'interrupt', target })).error?.code, 'cancel-conflict');
    view.detach();
    await f.call({ op: 'settings', idleMinutes: 0 });
    session.finish();
    await tick();
    // Even an untargeted interrupt while idle cannot undo the pending user stop.
    assert.equal(ok(await f.call({ op: 'cancel', key, cause: 'interrupt' })).outcome, 'skipped');
    // Idle, nobody attached, but b still waits for the cancel to settle.
    assert.deepEqual(session.submitted, ['a']);
    assert.equal(f.hub.liveSessions().length, 1);
    answer.resolve({ stillQueued: [], outcome: 'confirmed' });
    assert.deepEqual(ok(await cancelling).stillQueued, ['b']);
    assert.deepEqual(session.submitted, ['a', 'b']);
  });

  test(`${name}: the queue has a cap, past which input is refused, not held`, async t => {
    const f = fixture(t, Hub, commands, run);
    const { key } = await f.open();
    await f.submit(key, 'first', 'turn');
    for (let index = 0; index < 20; index += 1) assert.equal(ok(await f.submit(key, `q${index}`)).accepted, true);
    const refused = ok(await f.submit(key, 'one too many'));
    assert.equal(refused.accepted, false);
    assert.equal(refused.dropped, true);
  });

  test(`${name}: Claude and Codex queue for themselves; the hub passes their follow-ups on`, async t => {
    const f = fixture(t, Hub, commands, run);
    for (const backendId of ['claude', 'codex']) {
      const { key, session, pending } = await f.open(backendId);
      assert.equal(ok(await f.call({ op: 'capabilities', key })).queues, true);
      await f.submit(key, 'later');
      await f.submit(key, 'now-ish', 'steer');
      assert.deepEqual(session.submitted, [['later', 'followup'], ['now-ish', 'steer']]);
      assert.deepEqual(pending(), []);
    }
  });
}
