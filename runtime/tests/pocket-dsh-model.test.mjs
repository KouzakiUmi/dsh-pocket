// Built-in DSH room seats: model capabilities/model RPC over dsh/<session>.
// Synthetic DSH engine interfaces only; no real session, credential or global settings are touched.
import assert from 'node:assert/strict';
import { mkdtempSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { AgentHub as HostHub } from '../agent-host/lib/agents/hub.js';
import { Peers as HostPeers } from '../agent-host/lib/agents/peers.js';
import { mountDshPeer } from '../bridge/dsh-go-bridge/lib/agents/dsh-peer.js';
import { AgentHub as BridgeHub } from '../bridge/dsh-go-bridge/lib/agents/hub.js';
import { createAgentCommands, runAgentCommand } from '../bridge/dsh-go-bridge/lib/agents/commands.js';

const tick = () => new Promise(resolve => setImmediate(resolve));

function makeWorld(t, {
  Hub = BridgeHub,
  addAgent = true,
  withModel = true,
  origin = 'user',
  agentCtxGet = true,
  rootLlm = true,
  resolveGate,
  resolveThrows = false,
  selectThrows = false,
  listProvidersThrows = false,
  initial = { provider: 'alpha', model: 'm1', reasoningEffort: 'high' },
} = {}) {
  const chains = new Map(), agents = new Map(), calls = {
    select: [], resolve: [], listProviders: 0, listModels: [],
    resolveAgent: 0, create: 0, prompt: 0, save: 0, defaultRead: 0,
  };
  let current = initial === null ? null : { ...initial };
  const providers = [
    { id: 'alpha', name: 'Alpha' },
    { id: 'beta', name: 'Beta' },
    { id: 'gamma', name: 'Gamma' },
    { id: 'broken', name: 'Broken' },
  ];
  const llm = {
    listProviders() {
      calls.listProviders += 1;
      if (listProvidersThrows) throw new Error('registry down');
      return providers;
    },
    async listModels(provider) {
      calls.listModels.push(provider);
      if (provider === 'broken') throw new Error('provider down');
      if (provider === 'alpha') return [
        { provider: 'alpha', id: 'm1', name: 'Alpha One' },
        { provider: 'alpha', id: 'm2', name: 'Alpha Two', description: 'Fast' },
      ];
      if (provider === 'beta') return [
        { provider: 'beta', id: 'm1', name: 'Beta One' },
        { provider: 'beta', id: 'm2', name: 'Beta Two' },
      ];
      if (provider === 'gamma') return [{ provider: 'gamma', id: 'solo', name: 'Gamma Solo' }];
      return [];
    },
    async resolveCallConfig(selection) {
      calls.resolve.push({ ...selection });
      if (resolveGate) await resolveGate;
      if (resolveThrows) throw new Error('route unavailable');
      return selection;
    },
  };
  const model = withModel ? {
    current: () => (current ? { ...current } : undefined),
    select: selection => {
      calls.select.push({ ...selection });
      if (selectThrows) throw new Error('selection rejected');
      current = { ...selection };
    },
  } : undefined;
  const agent = {
    status: 'idle',
    session: { id: 'one', header: { cwd: '/work', origin }, snapshotEvents: () => [] },
    ...(model === undefined ? {} : { model }),
    ctx: agentCtxGet ? { get: name => (name === 'llm' ? llm : undefined) } : { plugin() {} },
  };
  if (addAgent) agents.set('one', agent);
  const ctx = {
    on(name, handler, first) {
      const chain = chains.get(name) ?? chains.set(name, []).get(name);
      chain[first ? 'unshift' : 'push'](handler);
      return () => chain.splice(chain.indexOf(handler), 1);
    },
    get(name) {
      if (name === 'agents') return { get: id => agents.get(id), list: () => [...agents.values()] };
      if (name === 'llm') return rootLlm ? llm : undefined;
      if (name === 'sessionController') return {
        create: async () => { calls.create += 1; throw new Error('must not create'); },
        resolveAgent: async () => { calls.resolveAgent += 1; throw new Error('must not resume'); },
        prompt: async () => { calls.prompt += 1; throw new Error('must not send'); },
      };
      if (name === 'agentDefaultModel') return {
        currentSelection: () => { calls.defaultRead += 1; return { provider: 'global', model: 'global' }; },
        saveSelection: async () => { calls.save += 1; throw new Error('must not save globally'); },
      };
      return undefined;
    },
    waterfall(name, request, fallback) {
      const run = i => { const h = chains.get(name)?.[i]; return h ? h(request, () => run(i + 1)) : fallback(); };
      return run(0);
    },
    event(name, ...args) { for (const handler of chains.get(name) ?? []) handler(...args); },
  };
  const root = mkdtempSync(join(tmpdir(), 'pocket-dsh-model-'));
  let hub;
  const dsh = mountDshPeer(ctx, { getPeers: () => hub.peers, wanted: () => true });
  hub = new Hub({ dataRoot: root, load: async () => ({ ACP_PRESETS: [] }), peers: [dsh.driver] });
  dsh.use(hub.peers);
  const ops = createAgentCommands(hub);
  t.after(async () => {
    await hub.dispose();
    rmSync(root, { recursive: true, force: true });
  });
  return {
    ctx, agents, calls, llm, agent, hub, ops, dsh,
    run: message => runAgentCommand(ops, { id: 1, ...message }),
    current: () => (current === null ? null : { ...current }),
  };
}

const OPTIONS = [
  { id: 'alpha/m1', label: 'Alpha One' },
  { id: 'alpha/m2', label: 'Alpha Two', description: 'Fast' },
  { id: 'beta/m1', label: 'Beta One' },
  { id: 'beta/m2', label: 'Beta Two' },
  { id: 'gamma/solo', label: 'Gamma Solo' },
];

for (const [name, Hub] of [['host', HostHub], ['bridge', BridgeHub]]) {
  test(`${name}: dsh/<session> capabilities read current/options and model switches only that session`, async t => {
    const f = makeWorld(t, { Hub });
    const caps = await f.run({ op: 'capabilities', key: 'dsh/one' });
    assert.equal(caps.ok, true, JSON.stringify(caps));
    assert.deepEqual(caps.result.models, { current: 'alpha/m1', options: OPTIONS });
    assert.equal(caps.result.permissions, false);
    assert.equal(caps.result.questions, false);
    assert.equal(caps.result.queues, true);
    assert.equal(caps.result.images, null);
    assert.equal(caps.result.modes, null);
    assert.equal(caps.result.effort, null);
    assert.deepEqual(caps.result.commands, []);
    assert.equal(caps.result.auth, null);
    assert.deepEqual((await f.hub.peers.capabilities('dsh/one')).models, { current: 'alpha/m1', options: OPTIONS });
    assert.deepEqual(f.calls.select, []);
    assert.deepEqual(f.calls.resolve, []);
    assert.equal(f.calls.resolveAgent + f.calls.create + f.calls.prompt + f.calls.save + f.calls.defaultRead, 0);
    assert.equal(f.calls.listProviders, 2);
    assert.deepEqual(f.calls.listModels, ['alpha', 'beta', 'gamma', 'broken', 'alpha', 'beta', 'gamma', 'broken']);

    const switched = await f.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
    assert.equal(switched.ok, true, JSON.stringify(switched));
    assert.deepEqual(switched.result, { kind: 'switched' });
    assert.deepEqual(f.calls.select, [{ provider: 'alpha', model: 'm2' }]);
    assert.deepEqual(f.calls.resolve, [{ provider: 'alpha', model: 'm2' }]);
    assert.deepEqual(f.current(), { provider: 'alpha', model: 'm2' });
    assert.equal(f.calls.resolveAgent + f.calls.create + f.calls.prompt + f.calls.save + f.calls.defaultRead, 0);

    const after = await f.run({ op: 'capabilities', key: 'dsh/one' });
    assert.equal(after.result.models.current, 'alpha/m2');

    // A unique raw model id is resolved to its listed provider/model entry.
    const fallback = await f.run({ op: 'model', key: 'dsh/one', model: 'solo' });
    assert.deepEqual(fallback.result, { kind: 'switched' });
    assert.deepEqual(f.calls.select.at(-1), { provider: 'gamma', model: 'solo' });
    assert.equal((await f.run({ op: 'capabilities', key: 'dsh/one' })).result.models.current, 'gamma/solo');

    // The session-scoped selection was the only write: no global default, resume, create or prompt.
    assert.equal(f.calls.resolveAgent + f.calls.create + f.calls.prompt + f.calls.save + f.calls.defaultRead, 0);
  });
}

test('dsh/<session> model refuses unlisted, ambiguous and invalid routes without global writes', async t => {
  const f = makeWorld(t);
  const missing = await f.run({ op: 'model', key: 'dsh/one', model: 'alpha/nope' });
  assert.equal(missing.ok, true);
  assert.deepEqual(missing.result, { kind: 'refused', reason: 'model is unavailable' });
  const ambiguous = await f.run({ op: 'model', key: 'dsh/one', model: 'm2' });
  assert.equal(ambiguous.ok, true);
  assert.equal(ambiguous.result.kind, 'refused');
  assert.match(ambiguous.result.reason, /more than one provider/);
  assert.deepEqual(f.calls.select, []);
  assert.deepEqual(f.calls.resolve, []);
  assert.equal(f.calls.resolveAgent + f.calls.create + f.calls.prompt + f.calls.save + f.calls.defaultRead, 0);

  const gated = makeWorld(t, { resolveThrows: true });
  const rejected = await gated.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
  assert.deepEqual(rejected.result, { kind: 'refused', reason: 'route unavailable' });
  assert.deepEqual(gated.calls.select, []);
  assert.deepEqual(gated.calls.resolve, [{ provider: 'alpha', model: 'm2' }]);

  const badSelect = makeWorld(t, { selectThrows: true });
  const failed = await badSelect.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
  assert.deepEqual(failed.result, { kind: 'refused', reason: 'selection rejected' });
  assert.equal(badSelect.calls.save + badSelect.calls.resolveAgent + badSelect.calls.create + badSelect.calls.prompt, 0);

  const down = makeWorld(t, { listProvidersThrows: true });
  const caps = await down.run({ op: 'capabilities', key: 'dsh/one' });
  assert.equal(caps.ok, true);
  assert.deepEqual(caps.result.models, { current: 'alpha/m1', options: [] });
  const noOptions = await down.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
  assert.equal(noOptions.result.kind, 'refused');
  assert.deepEqual(down.calls.select, []);
});

test('dsh/<session> never resolves, creates, prompts or resumes a cold session; missing model stays unsupported', async t => {
  const cold = makeWorld(t, { addAgent: false });
  for (const op of ['capabilities', 'model']) {
    const reply = await cold.run(op === 'capabilities'
      ? { op, key: 'dsh/one' }
      : { op, key: 'dsh/one', model: 'alpha/m2' });
    assert.equal(reply.ok, false);
    assert.equal(reply.error.code, 'not-live');
  }
  assert.equal(cold.calls.resolveAgent + cold.calls.create + cold.calls.prompt + cold.calls.save + cold.calls.defaultRead, 0);

  const noModel = makeWorld(t, { withModel: false });
  const caps = await noModel.run({ op: 'capabilities', key: 'dsh/one' });
  assert.equal(caps.ok, true);
  assert.equal(caps.result.models, null);
  const refused = await noModel.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
  assert.equal(refused.ok, false);
  assert.equal(refused.error.code, 'unsupported');
  assert.equal(noModel.calls.resolveAgent + noModel.calls.create + noModel.calls.prompt + noModel.calls.save, 0);

  const subagent = makeWorld(t, { origin: 'subagent' });
  const deniedCaps = await subagent.run({ op: 'capabilities', key: 'dsh/one' });
  assert.equal(deniedCaps.ok, false);
  assert.equal(deniedCaps.error.code, 'unsupported');
  const deniedModel = await subagent.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
  assert.equal(deniedModel.ok, false);
  assert.equal(deniedModel.error.code, 'unsupported');
  assert.equal(subagent.calls.select.length + subagent.calls.resolve.length, 0);

  // The agent's scoped context may be absent, while the host llm registry is still read-only available.
  const rootModel = makeWorld(t, { agentCtxGet: false });
  assert.equal((await rootModel.run({ op: 'capabilities', key: 'dsh/one' })).result.models.current, 'alpha/m1');
  assert.equal((await rootModel.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' })).result.kind, 'switched');

  // Concurrent removal of the live session during route validation stops the write.
  const gate = Promise.withResolvers();
  const changing = makeWorld(t, { resolveGate: gate.promise });
  const pending = changing.run({ op: 'model', key: 'dsh/one', model: 'alpha/m2' });
  for (let i = 0; i < 100 && changing.calls.resolve.length === 0; i++) await tick();
  assert.deepEqual(changing.calls.resolve, [{ provider: 'alpha', model: 'm2' }]);
  changing.agents.delete('one');
  gate.resolve();
  const changed = await pending;
  assert.deepEqual(changed.result, { kind: 'refused', reason: 'the DSH session changed' });
  assert.deepEqual(changing.calls.select, []);
  assert.equal(changing.calls.create + changing.calls.resolveAgent + changing.calls.prompt + changing.calls.save, 0);
});

test('Peers forwards capabilities/setModel to the owning driver only for local keys', async t => {
  const f = makeWorld(t, { Hub: HostHub });
  const peers = new HostPeers([f.dsh.driver]);
  const caps = await peers.capabilities('dsh/one');
  assert.equal(caps.models.current, 'alpha/m1');
  assert.deepEqual(caps.models.options, OPTIONS);
  const result = await peers.setModel('dsh/one', 'beta/m1');
  assert.deepEqual(result, { kind: 'switched' });
  assert.deepEqual(f.calls.select.at(-1), { provider: 'beta', model: 'm1' });
  assert.equal(await peers.capabilities('dsh/missing'), undefined);
  assert.equal(await peers.setModel('dsh/missing', 'beta/m1'), undefined);
});
