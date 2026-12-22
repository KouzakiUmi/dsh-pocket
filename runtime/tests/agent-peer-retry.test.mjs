// A transient socket failure must not make an already-started room task start over.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { idOf, stage, tick } from './fixtures/room-stage.mjs';

const CONNECTION_ERROR = 'Connection error.: HTTP/2: connection unresponsive (UND_ERR_SOCKET)';
const NOW = 1_000_000;

async function flush(rounds = 40) {
  for (let i = 0; i < rounds; i++) await tick();
}

async function waitFor(ready, message) {
  for (let i = 0; i < 500; i++) {
    if (ready()) return;
    await tick();
  }
  assert.fail(message);
}

async function advance(t, milliseconds) {
  t.mock.timers.tick(milliseconds);
  await flush();
}

function clock(t) {
  t.mock.timers.enable({ apis: ['setTimeout', 'Date'], now: NOW });
  t.after(() => t.mock.timers.reset());
}

test('a started room task resumes after a socket failure and completes exactly once', async t => {
  clock(t);
  const failed = Promise.withResolvers();
  let key, taskId, doneCalls = 0;
  const s = await stage(t, ['a'], async turn => {
    if (turn.n === 1) {
      const view = await turn.call('work', { add: { title: 'resume once' } });
      taskId = idOf(view, 'resume once');
      await turn.call('work', { take: taskId });
      key = turn.key;
      failed.resolve();
      throw new Error(CONNECTION_ERROR);
    }
    if (turn.n === 2) {
      await turn.call('work', { done: 'finished once' });
      doneCalls += 1;
      return 'finished once';
    }
    return 'PASS'; // The normal finish review, not another attempt at the task.
  });
  const room = await s.rooms.open({ agents: ['a'], cwd: '/work', text: 'do the work' });
  await failed.promise;
  await flush();
  assert.equal(s.sessions.get(key).turns, 1);
  assert.deepEqual([...s.room(room).board().keys()], [taskId]);
  assert.deepEqual(s.tasks(room), ['resume once doing a']);

  await advance(t, 499);
  assert.equal(s.sessions.get(key).turns, 1, 'do not retry before the 500 ms backoff');
  assert.deepEqual(s.tasks(room), ['resume once doing a'], 'keep the started task with its owner while waiting');
  await advance(t, 1);
  await waitFor(() => doneCalls === 1, 'the socket failure did not resume the started task');
  await waitFor(() => s.sessions.get(key).turns === 3 && s.running() === 0, 'the finish review did not settle');
  await flush();
  assert.equal(s.sessions.get(key).turns, 3, 'do not deliver the resumed task twice');
  assert.equal(doneCalls, 1, 'finish the original task only once');
  assert.deepEqual(s.tasks(room), ['resume once done a finished once']);
  assert.equal(s.said(room).filter(line => line === 'a: finished once').length, 1);
  assert.match(s.sessions.get(key).heard[1], new RegExp(`${taskId} "resume once": yours`));
  assert.match(s.sessions.get(key).heard[2], /Every task .* is done/);
});

test('a second socket failure uses the 1500 ms backoff on the same task', async t => {
  clock(t);
  const attempts = [];
  let key, taskId, doneCalls = 0;
  const s = await stage(t, ['a'], async turn => {
    if (turn.n <= 3) attempts.push(Date.now());
    if (turn.n === 1) {
      const view = await turn.call('work', { add: { title: 'retry twice' } });
      taskId = idOf(view, 'retry twice');
      await turn.call('work', { take: taskId });
      key = turn.key;
      throw new Error(CONNECTION_ERROR);
    }
    if (turn.n === 2) throw new Error(CONNECTION_ERROR);
    if (turn.n === 3) {
      await turn.call('work', { done: 'finished after two retries' });
      doneCalls += 1;
      return 'finished after two retries';
    }
    return 'PASS';
  });
  const room = await s.rooms.open({ agents: ['a'], cwd: '/work', text: 'do the work' });
  await waitFor(() => attempts.length === 1, 'the first attempt did not start');
  await flush();
  assert.deepEqual(s.tasks(room), ['retry twice doing a']);

  await advance(t, 499);
  assert.equal(attempts.length, 1);
  await advance(t, 1);
  await waitFor(() => attempts.length === 2, 'the first retry did not start after 500 ms');
  await flush();
  assert.deepEqual(s.tasks(room), ['retry twice doing a']);

  await advance(t, 1499);
  assert.equal(attempts.length, 2, 'do not retry before the 1500 ms backoff');
  await advance(t, 1);
  await waitFor(() => doneCalls === 1, 'the second retry did not finish the task');
  await waitFor(() => s.sessions.get(key).turns === 4 && s.running() === 0, 'the finish review did not settle');
  await flush();
  assert.equal(s.sessions.get(key).turns, 4, 'do not deliver either retry twice');
  assert.deepEqual(attempts.map(at => at - attempts[0]), [0, 500, 2000]);
  assert.equal(doneCalls, 1);
  assert.deepEqual(s.tasks(room), ['retry twice done a finished after two retries']);
  assert.match(s.sessions.get(key).heard[1], new RegExp(`${taskId} "retry twice": yours`));
  assert.match(s.sessions.get(key).heard[2], new RegExp(`${taskId} "retry twice": yours`));
  assert.match(s.sessions.get(key).heard[3], /Every task .* is done/);
});

for (const outcome of ['refused', 'stopped']) {
  test(`a ${outcome} room task is not retried`, async t => {
    clock(t);
    let key, taskId;
    const s = await stage(t, ['a'], async turn => {
      if (turn.n === 1) {
        const view = await turn.call('work', { add: { title: `${outcome} work` } });
        taskId = idOf(view, `${outcome} work`);
        await turn.call('work', { take: taskId });
        key = turn.key;
        throw Object.assign(new Error(CONNECTION_ERROR), { outcome });
      }
      return 'PASS';
    });
    const room = await s.rooms.open({ agents: ['a'], cwd: '/work', text: 'do the work' });
    await waitFor(() => Boolean(key), 'the first attempt did not start');
    await flush();
    assert.deepEqual([...s.room(room).board().keys()], [taskId]);

    await advance(t, 5000);
    const session = s.sessions.get(key);
    assert.equal(session.heard.some(text => text.includes('Automatic retry')), false);
    if (outcome === 'refused') {
      // The existing permission reminder asks for a different approach.
      assert.equal(session.turns, 2);
      assert.match(session.heard[1], /^The person did not allow/);
    } else assert.equal(session.turns, 1);
  });
}

test('socket failures stop after two retries', async t => {
  clock(t);
  const attempts = [];
  let key, taskId;
  const s = await stage(t, ['a'], async turn => {
    if (turn.n === 1) {
      const view = await turn.call('work', { add: { title: 'bounded retries' } });
      taskId = idOf(view, 'bounded retries');
      await turn.call('work', { take: taskId });
      key = turn.key;
    }
    attempts.push(Date.now());
    throw new Error(CONNECTION_ERROR);
  });
  const room = await s.rooms.open({ agents: ['a'], cwd: '/work', text: 'do the work' });
  await waitFor(() => attempts.length === 1, 'the first attempt did not start');
  await flush();
  await advance(t, 500);
  await waitFor(() => attempts.length === 2, 'the first retry did not start');
  await flush();
  await advance(t, 1500);
  await waitFor(() => attempts.length === 3, 'the second retry did not start');
  await flush();
  assert.deepEqual(attempts.map(at => at - attempts[0]), [0, 500, 2000]);

  await advance(t, 10_000);
  assert.equal(attempts.length, 3, 'do not take a third retry');
  assert.equal(s.sessions.get(key).turns, 3);
  assert.deepEqual([...s.room(room).board().keys()], [taskId]);
});
