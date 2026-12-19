// Pi peer opens confirm defaults outside the serialized open queue. While
// that confirmation is pending, submits must not reach the live session and
// another agent must still open; a closed key reopened as the same session
// must survive the old open's late failure.
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { AgentHub as BridgeHub } from '../bridge/dsh-go-bridge/lib/agents/hub.js';

const hubTypes = [['host', AgentHub], ['bridge', BridgeHub]];
function fakeModule({ piModelSet, piEffortSet } = {}) {
  const submitted = [], disposed = [], instances = [], calls = [];
  const makeBackend = (id, label, onModelSet) => {
    let next = 0;
    return {
      id,
      descriptor: { label },
      detect: async () => ({ installed: true, auth: 'ok', version: '1.0.0' }),
      async open(target) {
        const sessionId = target.kind === 'resume' ? target.sessionId : `${id.replace(/^acp:/, '')}-${++next}`;
        const state = { model: target.kind === 'resume' ? 'kept-model' : 'initial-model', effort: 'low' };
        const instance = { id: instances.length + 1, sessionId, state };
        instances.push(instance);
        return {
          ref: { backendId: id, sessionId },
          cwd: target.cwd,
          status: 'idle',
          capabilities: {
            native: {},
            models: {
              list: async () => [],
              current: () => ({ model: state.model }),
              set: async ({ model }) => {
                calls.push([sessionId, 'model', model]);
                if (onModelSet) await onModelSet({ instance, state, model });
                else state.model = model;
                return { kind: 'switched' };
              },
            },
            effort: {
              levels: () => ['low', 'high'],
              current: () => state.effort,
              set: async effort => {
                calls.push([sessionId, 'effort', effort]);
                if (id === 'acp:pi' && piEffortSet) await piEffortSet({ state, effort });
                else state.effort = effort;
              },
            },
          },
          history: async () => [],
          subscribe: () => () => {},
          submit: async input => {
            submitted.push([instance.id, input.text]);
            return { accepted: true };
          },
          cancel: async () => ({ outcome: 'confirmed' }),
          dispose: async () => { disposed.push(instance.id); },
        };
      },
    };
  };
  const pi = makeBackend('acp:pi', 'Pi', piModelSet);
  return {
    module: {
      claudeBackend: makeBackend('claude', 'Claude'),
      codexBackend: makeBackend('codex', 'Codex'),
      ACP_PRESETS: [{ key: 'pi', label: 'Pi' }],
      createAcpBackend: spec => spec.key === 'pi' ? pi : makeBackend(`acp:${spec.key}`, spec.label),
      useClaudeSdkModule() {},
      closeAllCodexHubs() {},
    },
    calls,
    submitted,
    disposed,
    instances,
  };
}

function openHub(t, Hub, fake) {
  const dataRoot = mkdtempSync(join(tmpdir(), 'agent-peer-pi-pending-'));
  const hub = new Hub({ dataRoot, load: async () => fake.module, peers: [] });
  t.after(async () => {
    await hub.dispose().catch(() => {});
    rmSync(dataRoot, { recursive: true, force: true, maxRetries: 5, retryDelay: 100 });
  });
  return hub;
}

for (const [name, Hub] of hubTypes) {
  test(`${name}: new Pi peers confirm model before effort and leave resumed defaults untouched`, async t => {
    let confirmModel = false, confirmEffort = true;
    const fake = fakeModule({
      piModelSet: ({ state, model }) => { if (confirmModel) state.model = model; },
      piEffortSet: ({ state, effort }) => { if (confirmEffort) state.effort = effort; },
    });
    const hub = openHub(t, Hub, fake);
    const model = 'dsh-go-alpha/org/model-v1';
    await hub.keepPeerDefaults({ 'acp:pi': { model, effort: 'high' } });
    const open = () => hub.peers.open('acp:pi', '/work');
    await assert.rejects(open(), { code: 'pi-config-unconfirmed' });
    assert.deepEqual(fake.disposed, [1]);
    assert.deepEqual(fake.calls.splice(0), [['pi-1', 'model', model]]);

    confirmModel = true;
    confirmEffort = false;
    await assert.rejects(open(), { code: 'pi-config-unconfirmed' });
    assert.deepEqual(fake.disposed, [1, 2]);
    assert.deepEqual(fake.calls.splice(0), [['pi-2', 'model', model], ['pi-2', 'effort', 'high']]);

    confirmEffort = true;
    assert.equal(await open(), 'acp:pi/pi-3');
    assert.deepEqual(fake.calls.splice(0), [['pi-3', 'model', model], ['pi-3', 'effort', 'high']]);
    assert.deepEqual(fake.disposed, [1, 2]);
    assert.equal(await hub.peers.open('acp:pi', '/work', 'acp:pi/kept'), 'acp:pi/kept');
    assert.deepEqual(fake.calls, []);
    assert.deepEqual(fake.instances.at(-1).state, { model: 'kept-model', effort: 'low' });
  });
}

test('pending Pi defaults refuse submit without delivery and leave another agent openable', { timeout: 10000 }, async t => {
  for (const [name, Hub] of hubTypes) {
    const entered = Promise.withResolvers(), release = Promise.withResolvers();
    const fake = fakeModule({
      piModelSet: async ({ state, model }) => {
        entered.resolve();
        await release.promise;
        state.model = model;
      },
    });
    const hub = openHub(t, Hub, fake);
    await hub.keepPeerDefaults({ 'acp:pi': { model: 'org/model' } });
    const opening = hub.peers.open('acp:pi', '/work');
    await entered.promise;
    const key = 'acp:pi/pi-1';
    assert.ok(hub.liveSessions().some(session => session.key === key), `${name}: Pi is live while defaults confirm`);

    const refused = await hub.submit(key, { text: 'must not be delivered', clientMessageId: 'pending-1' }, 'turn');
    assert.equal(refused.accepted, false, `${name}: submit refused while Pi defaults are pending`);
    assert.equal(refused.dropped, true, `${name}: refused input is dropped`);
    assert.deepEqual(fake.submitted, [], `${name}: backend never received the refused input`);

    const other = await hub.peers.open('claude', '/work');
    assert.equal(other, 'claude/claude-1', `${name}: another agent opens while Pi defaults await`);
    assert.deepEqual(fake.instances[0].state, { model: 'initial-model', effort: 'low' }, `${name}: Pi defaults still pending`);

    release.resolve();
    assert.equal(await opening, key, `${name}: Pi opens normally once defaults confirm`);
    assert.equal(fake.instances[0].state.model, 'org/model', `${name}: Pi default model was applied`);
  }
});

test('reopening a pending Pi key survives the old setup failure and keeps the new instance', { timeout: 10000 }, async t => {
  for (const [name, Hub] of hubTypes) {
    const entered = Promise.withResolvers(), release = Promise.withResolvers();
    const fake = fakeModule({
      piModelSet: async ({ instance, state, model }) => {
        if (instance.id === 1) {
          entered.resolve();
          await release.promise;
          throw new Error('old model request failed');
        }
        state.model = model;
      },
    });
    const hub = openHub(t, Hub, fake);
    await hub.keepPeerDefaults({ 'acp:pi': { model: 'org/model' } });
    const key = 'acp:pi/pi-1';
    const opening = hub.peers.open('acp:pi', '/work');
    const openingError = opening.then(() => null, error => error);
    await entered.promise;

    await hub.close(key);
    const reopened = await hub.peers.open('acp:pi', '/work', key);
    assert.equal(reopened, key, `${name}: closed Pi key reopens the same session`);
    assert.equal(fake.instances.length, 2, `${name}: reopened Pi is a new instance`);

    release.resolve();
    const error = await openingError;
    assert.ok(error, `${name}: old Pi setup failure is reported`);
    assert.deepEqual(fake.disposed, [1], `${name}: only the old Pi instance was disposed`);
    assert.ok(hub.liveSessions().some(session => session.key === key), `${name}: reopened Pi remains live`);
    const accepted = await hub.submit(key, { text: 'new instance input', clientMessageId: 'after-reopen' }, 'turn');
    assert.equal(accepted.accepted, true, `${name}: reopened Pi accepts input`);
    assert.deepEqual(fake.submitted, [[2, 'new instance input']], `${name}: only the new Pi instance received input`);
  }
});
