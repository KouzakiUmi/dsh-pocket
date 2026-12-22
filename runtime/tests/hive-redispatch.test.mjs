// An integration task can be released before its author knows a follow-up
// task is needed. Completing that work should wake the designated member.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { idOf, offered, stage } from './fixtures/room-stage.mjs';

for (const release of ['drop', 'idle']) {
  test(`reserved work is offered again after progress following ${release} release`, async t => {
    const agents = ['a', 'b'];
    const offers = [];
    let integration;
    const s = await stage(t, agents, async ({ agent, text, call }) => {
      if (text.includes('opened a room')) {
        const view = await call('work', { add: { title: 'integrate', for: 'a' } });
        integration = idOf(view, 'integrate');
        await call('work', { take: integration });
        if (release === 'drop') await call('work', { drop: integration });
      } else if (offered(text)) {
        const take = offered(text);
        if (take === integration) offers.push([agent, text.includes('"patch": done by b')]);
        await call('work', { take });
        await call('work', { done: take === integration ? 'merged' : 'fixed' });
      }
      return 'PASS';
    });
    const id = await s.rooms.open({ agents, cwd: '/work', text: 'prepare integration' });
    await s.settle();
    assert.deepEqual(s.tasks(id), ['integrate open']);
    assert.equal(s.sessions.get('a/1').turns, release === 'idle' ? 2 : 1, 'only the idle holder is reminded once');

    // No message from the person, which would itself reset the retry guards.
    await s.rooms.work('a/1', { add: { title: 'patch', for: 'b' } });
    await s.settle();
    assert.deepEqual(offers, [['a', true]], 'offer only to the owner, only after the patch is done');
    assert.deepEqual(s.tasks(id), ['integrate done a merged', 'patch done b fixed']);
  });
}

test('a reserved task cannot be taken or offered until its dependency finishes', async t => {
  const agents = ['a', 'b'];
  const offers = [];
  let integration, patch;
  const s = await stage(t, agents, async ({ agent, text, call }) => {
    if (text.includes('opened a room')) {
      const view = await call('work', { add: [
        { title: 'integrate', for: 'a', needs: ['patch'] },
        { title: 'patch', for: 'b' },
      ] });
      integration = idOf(view, 'integrate');
      patch = idOf(view, 'patch');
    } else if (offered(text)) {
      const take = offered(text);
      offers.push([agent, take]);
      await call('work', { take });
      await call('work', { drop: take });
    }
    return 'PASS';
  });
  const id = await s.rooms.open({ agents, cwd: '/work', text: 'wait for patch' });
  await s.settle();
  assert.deepEqual(offers, [['b', patch]]);
  await assert.rejects(s.rooms.work('a/1', { take: integration }), /waits for/);
  await s.rooms.work('b/2', { take: patch, done: 'ready' });
  await s.settle();
  assert.deepEqual(offers, [['b', patch], ['a', integration]]);
  assert.deepEqual(s.tasks(id), ['integrate open', 'patch done b ready']);
  assert.equal(s.room(id).paused, false);
});

// Replicated progress goes through the same scheduling rules as local work.
// The owner drops every offer so an accidental retry loop is visible.
for (const mode of ['reserved', 'paused', 'stopped', 'unreserved']) {
  test(`remote completion only retries active reservations once: ${mode}`, async t => {
    const agents = ['a'];
    const s = await stage(t, agents, async ({ text, call }) => {
      if (text.includes('opened a room')) {
        const add = { title: 'integrate' };
        if (mode !== 'unreserved') add.for = 'a';
        await call('work', { add });
      } else if (offered(text)) {
        await call('work', { take: offered(text), drop: 'waiting for changes' });
        if (mode === 'stopped') throw Object.assign(new Error('member stop'), { outcome: 'stopped' });
      }
      return 'PASS';
    });
    const id = await s.rooms.open({ agents, cwd: '/work', text: 'prepare integration' });
    await s.settle();
    const owner = s.sessions.get('a/1');
    assert.equal(owner.turns, 2, 'opening and one offer before any progress');
    if (mode === 'paused') await s.rooms.stop({ room: id });

    const remote = await stage(t, ['c'], async () => 'PASS', undefined, 'remote');
    const feed = remote.node.feed(`t/${id}`);
    feed.append({ id: '99.remote.add', at: [99, 'remote'], time: Date.now(), by: 'c', add: { id: 'fix', title: 'fix' } });
    feed.append({ id: '100.remote.done', at: [100, 'remote'], time: Date.now(), by: 'c', task: 'fix', on: '99.remote.add',
      change: { state: 'done', who: 'c', result: 'ready' } });
    const out = s.node.link(remote.node.id, frame => setImmediate(() => back.receive(structuredClone(frame))));
    const back = remote.node.link(s.node.id, frame => setImmediate(() => out.receive(structuredClone(frame))));
    s.rooms.join(id, remote.node.id);
    await s.settle();
    assert.deepEqual(s.tasks(id), ['integrate open', 'fix done c ready']);
    assert.equal(s.room(id).paused, mode === 'paused');
    assert.equal(owner.turns, mode === 'reserved' ? 3 : 2);
    assert.equal(owner.heard.filter(offered).length, owner.turns - 1, 'no forced assignment');
  });
}

test('room stop during retry backoff cancels the timer and leaves ownership intact', async t => {
  const s = await stage(t, ['a'], async ({ call }) => {
    const view = await call('work', { add: { title: 'patch' } });
    await call('work', { take: idOf(view, 'patch') });
    throw new Error('ECONNRESET');
  });
  const room = await s.rooms.open({ agents: ['a'], cwd: '/work', text: 'start' });
  await s.settle();
  assert.deepEqual(s.tasks(room), ['patch doing a']);
  assert.equal(s.peers.expects('a/1'), true);
  await s.rooms.stop({ room });
  assert.equal(s.peers.expects('a/1'), false);
  await new Promise(resolve => setTimeout(resolve, 600));
  assert.equal(s.sessions.get('a/1').turns, 1);
  assert.deepEqual(s.tasks(room), ['patch doing a']);
  assert.equal(s.room(room).paused, true);
});

test('a stopped room cannot retry a delegated ask or send a late answer', async t => {
  const s = await stage(t, ['a', 'b'], async ({ agent, text, call }) => {
    if (agent === 'b') throw new Error('connection reset');
    if (text.includes('opened a room')) await call('send', { to: 'b', message: 'review' });
    return 'PASS';
  });
  const room = await s.rooms.open({ agents: ['a', 'b'], cwd: '/work', text: 'start' });
  await s.settle();
  assert.equal(s.peers.expects('b/2'), true);
  await s.rooms.stop({ room });
  await new Promise(resolve => setTimeout(resolve, 600));
  assert.equal(s.sessions.get('b/2').turns, 1);
  assert.equal(s.peers.expects('a/1'), false);
  assert.equal(s.room(room).all().some(e => e.kind === 'silent'), false);
});
