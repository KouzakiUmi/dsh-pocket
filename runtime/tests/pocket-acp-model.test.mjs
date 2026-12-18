import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createAcpBackend } from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';

// A real ACP pipe, with a local process standing in for the CLI. Deliver
// the first reply after a successful retry, then answer one more request.
const cli = `
  const legacy = process.argv[1] === 'legacy';
  const ids = ['local/one', 'local/two', 'other/three'];
  const config = currentValue => ({ configOptions: [{
    id: 'model', type: 'select', category: 'model', currentValue,
    options: ids.map(value => ({ value, name: value })),
  }] });
  const send = (id, result) => console.log(JSON.stringify({jsonrpc:'2.0', id, result}));
  let first;
  require('node:readline').createInterface({input: process.stdin}).on('line', line => {
    const {method, params, id} = JSON.parse(line);
    if (method === 'initialize') return send(id, {protocolVersion: 1});
    if (method === 'session/new') return send(id, {sessionId:'test', ...(legacy ? {
      models: {currentModelId: ids[0], availableModels: ids.map(modelId => ({modelId, name:modelId}))}
    } : config(ids[0]))});
    if (method !== (legacy ? 'session/set_model' : 'session/set_config_option')) process.exit(2);
    const model = params.value ?? params.modelId;
    if (model === ids[1]) { first = id; return; }
    send(id, legacy ? {} : config(model));
    if (first) { send(first, legacy ? {} : config(ids[1])); first = undefined; }
  });
`;

for (const [key, format] of [['opencode', 'config'], ['pi', 'config'], ['other', 'legacy']]) {
  test(key + ' drops a timed-out model reply and accepts a retry in the same session', { timeout: 5000 }, async t => {
    const backend = createAcpBackend({key, label:key, command:process.execPath, args:['-e', cli, format]});
    const cwd = process.cwd();
    const session = await backend.open({kind:'create', cwd}, {cwd, locale: () => 'en', debug() {}});
    t.after(() => session.dispose());
    const timeout = AbortSignal.timeout;
    let deadlines = 0;
    t.mock.method(AbortSignal, 'timeout', ms => {
      assert.equal(ms, 10_000);
      return timeout(++deadlines === 1 ? 10 : ms);
    });
    const events = [];
    session.subscribe(batch => events.push(...batch));
    const models = session.capabilities.models;
    assert.equal((await models.set({model:'local/two'})).kind, 'refused');
    assert.equal(models.current().model, 'local/one');
    assert.equal((await models.set({model:'other/three'})).kind, 'switched');
    assert.equal((await models.set({model:'local/one'})).kind, 'switched');
    assert.deepEqual(events.filter(e => e.type === 'model.changed').map(e => e.model), ['other/three', 'local/one']);
    assert.equal(session.status, 'idle');
    assert.equal(deadlines, 3);
  });
}
