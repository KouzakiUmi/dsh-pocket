// Real Host/bridge command paths and bundled Codex capability. No CLI, credentials or network.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { patchCodexQuota, pocketCodexQuota } from '../lib/pocket-codex-quota.mjs';

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  const lib = new URL('../' + root + '/lib/', import.meta.url);
  const { AgentHub } = await import(new URL('agents/hub.js', lib));
  const { createAgentCommands, runAgentCommand } = await import(new URL('agents/commands.js', lib));
  const bundle = readFileSync(new URL('vendor/agent-backends/agent-backends.mjs', lib), 'utf8');
  const manifest = JSON.parse(readFileSync(new URL('vendor/agent-backends/manifest.json', lib), 'utf8'));
  function capability(hub, auth = { source: 'codex-login', route: { firstParty: true } }) {
    const slice = (start, end, after = 0) => {
      const at = bundle.indexOf(start, after), to = bundle.indexOf(end, at);
      assert.ok(at >= 0 && to > at);
      return bundle.slice(at, to);
    };
    const source = slice('var rec4 = ', 'var NOTIFY = ') +
      slice('function windowName(minutes)', '// ../../../../dshtui/wt-agent-backends/src/backends/codex/translate/question-reply.ts') +
      'let disposing = false, permanentlyLost = false, quotaRevision = 0;\n({' +
      slice('accountQuota: {', 'native: {}', bundle.indexOf('async function openCodexSession(')) + 'changed() { quotaRevision++; }})';
    return runInNewContext(source, { hub, deps: { auth } });
  }
  test(root + ': bundled quota uses official read-only endpoints and validates the session account', async () => {
    assert.equal(manifest.files['agent-backends.mjs'].sha256, createHash('sha256').update(bundle).digest('hex'));
    assert.equal(manifest.files['agent-backends.mjs'].bytes, Buffer.byteLength(bundle));
    assert.ok(bundle.includes(pocketCodexQuota.toString()));
    assert.throws(() => patchCodexQuota('unrecognized source'), /Review Pocket/);
    const calls = [];
    let account = { account: { type: 'chatgpt', email: 'PRIVATE' } };
    let result = { rateLimitsByLimitId: {
      codex: { primary: { usedPercent: 0, windowDurationMins: 300, resetsAt: 1800000000 },
        secondary: { usedPercent: 66, windowDurationMins: 10080 }, credits: { balance: '3.25' } },
      'PRIVATE': { primary: { usedPercent: 100, windowDurationMins: 60 }, credits: { balance: 'PRIVATE' } },
    } };
    const rpc = { async call(method, args) {
      calls.push([method, JSON.parse(JSON.stringify(args))]);
      if (method === 'account/read') return account;
      if (method === 'account/rateLimits/read') return typeof result === 'function' ? result() : result;
      throw new Error('unexpected RPC');
    } };
    for (const auth of [{ source: 'api-key' }, { source: 'channel' }, { source: 'codex-login', route: { firstParty: false, reason: 'base-url' } }]) {
      assert.equal((await capability(rpc, auth).accountQuota.read()).kind, 'api');
    }
    assert.equal(calls.length, 0);
    const caps = capability(rpc);
    const read = async () => JSON.parse(JSON.stringify(await caps.accountQuota.read()));
    assert.deepEqual(await read(), { kind: 'ok', buckets: [
      { label: 'codex', windows: [{ name: 'five_hour', utilization: 0, resetsAt: 1800000000000 },
        { name: 'seven_day', utilization: .66 }], balance: '3.25' },
      { label: '#2', windows: [{ name: '1h', utilization: 1 }] },
    ] });
    assert.deepEqual(calls, [['account/read', { refreshToken: false }], ['account/rateLimits/read', {}]]);
    result = { rateLimits: { primary: { usedPercent: -1 }, secondary: { usedPercent: '12' } } };
    assert.deepEqual(await read(), { kind: 'unavailable' });
    result = { rateLimits: { credits: { unlimited: true } } };
    assert.deepEqual(await read(), { kind: 'ok', buckets: [{ label: 'codex', windows: [], unlimited: true }] });
    for (const [code, kind] of [[403, 'denied'], [401, 'auth'], [429, 'limited'], [-32601, 'unsupported'], [500, 'unavailable']]) {
      result = () => { throw Object.assign(new Error('PRIVATE'), { code }); };
      assert.deepEqual(await read(), { kind });
    }
    result = () => { caps.changed(); return { rateLimits: { primary: { usedPercent: 98 } } }; };
    assert.deepEqual(await read(), { kind: 'unavailable' });
    account = { account: null, requiresOpenaiAuth: true };
    assert.deepEqual(await read(), { kind: 'signed-out' });
    assert.equal(calls.at(-1)[0], 'account/read');
    account = { account: { type: 'apiKey' } };
    assert.deepEqual(await read(), { kind: 'api' });
    assert.equal(calls.at(-1)[0], 'account/read');
  });
  test(root + ': account-quota never submits, rejects a replaced session and waits for an explicit read', async t => {
    const dataRoot = mkdtempSync(join(tmpdir(), 'quota-test-'));
    const calls = [];
    let pause;
    const caps = capability({ async call(method) {
      calls.push(method);
      if (method === 'account/read') return { account: { type: 'chatgpt' } };
      if (pause) await pause.promise;
      return { rateLimits: { primary: { usedPercent: 42 } } };
    } });
    const codexBackend = { id: 'codex', open: async () => ({
      ref: { backendId: 'codex', sessionId: 's' }, cwd: dataRoot, status: 'idle',
      capabilities: { accountQuota: caps.accountQuota }, subscribe: () => () => {}, history: async () => [],
      submit: () => assert.fail('quota must not submit'), dispose: async () => {},
    }) };
    const host = new AgentHub({ dataRoot, load: async () => ({
      ACP_PRESETS: [], useClaudeSdkModule() {}, claudeBackend: { id: 'claude' }, codexBackend,
    }) });
    t.after(async () => { await host.dispose(); rmSync(dataRoot, { recursive: true, force: true }); });
    const open = () => host.start({ backendId: 'codex', target: { kind: 'create', cwd: dataRoot } });
    const key = await open();
    const commands = createAgentCommands(host);
    const call = instanceId => runAgentCommand(commands, { op: 'account-quota', key, instanceId });
    const view = await host.view(key);
    assert.equal(view.capabilities.accountQuota, true);
    assert.equal((await call()).error.code, 'bad-request');
    assert.equal((await call('other')).error.code, 'not-live');
    assert.deepEqual(calls, []);
    assert.equal((await call(view.instanceId)).result.buckets[0].windows[0].utilization, .42);
    assert.deepEqual((await host.view(key)).submissions, []);
    pause = Promise.withResolvers();
    const pending = call(view.instanceId);
    await new Promise(resolve => setImmediate(resolve));
    assert.equal(calls.length, 4);
    await host.close(key);
    await open();
    pause.resolve();
    assert.equal((await pending).error.code, 'not-live');
    assert.equal((await call(view.instanceId)).error.code, 'not-live');
    assert.equal(calls.length, 4);
  });
}
