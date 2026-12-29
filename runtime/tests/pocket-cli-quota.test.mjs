// Offline fixtures. The two applications' real vendor code supplies the capability wiring.
import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { patchCliQuota, pocketAgyQuota, pocketClaudeQuota } from '../lib/pocket-cli-quota.mjs';

const first = { source: 'claude-login', route: { kind: 'first-party' } };
const method = 'usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET';
const reset = '2026-12-29T18:35:15.000Z';
const active = () => true;
const agy = { command: '/opt/tools/agy', cwd: '/workspace/session', args: ['acp'] };
const oauth = { AGY_ACP_ENABLE_OAUTH: '1', HOME: '/account/session' };
const ok = groups => JSON.stringify({
  status: 'SUCCESS', command: { name: 'usage', data: { groups } }, num_turns: 0,
  conversation_id: 'private', response: 'private', usage: { tokens: 1000 },
});
const usageHelp = 'Usage: agy.exe usage [flags]\r\n\r\nFlags:\r\n  --json           Shorthand for --output-format json\r\n';
function cli(output, { log = [], version = '1.6.5', help = usageHelp, error = null, stderr = '' } = {}) {
  return (file, args, options, callback) => {
    log.push({ file, args, options });
    if (args[0] === '--version') callback(null, version, '');
    else if (args[1] === '--help') callback(null, '', help);
    else callback(error, output, stderr);
  };
}

test('Claude: skip transcript scans, preserve units and restrict data to reviewed limits', async () => {
  const calls = [];
  const query = { [method](options) {
    calls.push([this, options]);
    return {
      session: { total_cost_usd: 999 }, behaviors: { private: 'private' },
      rate_limits_available: true,
      rate_limits: {
        five_hour: { utilization: 25, resets_at: reset },
        seven_day: { utilization: 0, resets_at: null },
        seven_day_sonnet: { utilization: 100, utilization_precise: 99.9 },
        seven_day_opus: { utilization: null },
        seven_day_oauth_apps: { utilization: -1 },
        model_scoped: [{ display_name: 'private', utilization: 2 }, { utilization: 101 }],
        extra_usage: { is_enabled: true, monthly_limit: 50, used_credits: 40 },
      },
    };
  } };
  const result = await pocketClaudeQuota(query, first, active);
  assert.deepEqual(calls, [[query, { skipBehaviors: true }]]);
  assert.deepEqual(result, { kind: 'ok', buckets: [
    { label: 'Claude', windows: [
      { name: 'five_hour', utilization: 0.25, resetsAt: Date.parse(reset) },
      { name: 'seven_day', utilization: 0 },
    ] },
    { label: 'Claude Sonnet', windows: [{ name: 'seven_day', utilization: 1 }] },
    { label: '#3', windows: [{ name: 'seven_day', utilization: 0.02 }] },
  ] });
});

test('Claude: absent method, missing profile scope, unknown route and API channels never manufacture limits', async () => {
  let calls = 0;
  const query = { [method]() {
    calls++;
    return { rate_limits_available: false, rate_limits: { five_hour: { utilization: 99 } } };
  } };
  for (const plan of [{ ...first, channel: true }, ...['cloud', 'api-key', 'auth-token'].map(source => ({ ...first, source })),
    ...['custom-endpoint', 'custom-oauth', 'gateway', 'api-key-helper', 'unix-socket'].map(kind => ({ ...first, route: { kind } }))]) {
    assert.deepEqual(await pocketClaudeQuota(query, plan, active), { kind: 'api' });
  }
  assert.deepEqual(await pocketClaudeQuota(query, { ...first, route: undefined }, active), { kind: 'unavailable' });
  assert.deepEqual(await pocketClaudeQuota({}, first, active), { kind: 'unsupported' });
  assert.equal(calls, 0);
  assert.deepEqual(await pocketClaudeQuota(query, first, active), { kind: 'unavailable' });
  assert.equal(calls, 1);
});

test('Claude: failures, timeouts and account changes discard all data', async () => {
  for (const [status, kind] of [[401, 'auth'], [403, 'denied'], [429, 'limited'], [500, 'unavailable']]) {
    const query = { [method]() { throw { status, message: 'private' }; } };
    assert.deepEqual(await pocketClaudeQuota(query, first, active), { kind });
  }
  assert.deepEqual(await pocketClaudeQuota({ [method]: () => new Promise(() => {}) }, first, active, 5), { kind: 'unavailable' });
  let valid = true;
  const result = await pocketClaudeQuota({ [method]() {
    valid = false;
    return { rate_limits_available: true, rate_limits: { five_hour: { utilization: 80 } } };
  } }, first, () => valid);
  assert.deepEqual(result, { kind: 'unavailable' });
});

test('AGY: run only the advertised shell command with the live process environment, no prompt or account details', async () => {
  const log = [];
  const sample = ok([
    { name: 'private', buckets: [
      { id: 'gemini-5h', window: '5h', remaining_fraction: 0.75, reset_time: reset },
      { id: 'gemini-weekly', window: 'weekly', remaining_fraction: 0 },
    ] },
    { name: 'private', buckets: [{ id: '3p-weekly', window: 'weekly', remaining_fraction: 1 }] },
    { name: 'private', buckets: [{ id: 'private', window: '5h', remaining_amount: 3 }] },
  ]);
  const result = await pocketAgyQuota(agy, oauth, 'oauth-personal', active, cli(sample, { log }));
  assert.deepEqual(log.map(a => a.args), [['--version'], ['usage', '--help'], ['usage', '--json']]);
  for (const { file, options } of log) {
    assert.equal(file, agy.command);
    assert.equal(options.cwd, agy.cwd);
    assert.equal(options.env, oauth);
    assert.equal(options.shell, false);
    assert.ok(options.timeout > 0 && options.maxBuffer <= 128 * 1024);
  }
  assert.deepEqual(result, { kind: 'ok', buckets: [
    { label: 'Gemini', windows: [
      { name: 'five_hour', utilization: 0.25, resetsAt: Date.parse(reset) },
      { name: 'seven_day', utilization: 1 },
    ] },
    { label: 'Claude / GPT', windows: [{ name: 'seven_day', utilization: 0 }] },
    { label: '#3', windows: [{ name: 'five_hour', remainingAmount: 3 }] },
  ] });
});

test('AGY: unverified commands, enterprise or disabled OAuth, API keys and prior clients cannot invoke usage', async () => {
  const log = [];
  const exec = cli('', { log, help: '  models     Check model usage\n' });
  for (const [env, methodId, kind] of [
    [oauth, 'gemini-api-key', 'api'], [{ ...oauth, GEMINI_API_KEY: 'private' }, undefined, 'api'],
    [oauth, 'none', 'signed-out'], [oauth, 'enterprise', 'unsupported'],
    [{ ...oauth, AGY_ADC_AUTH: 'true' }, undefined, 'unsupported'],
    [{ AGY_ACP_ENABLE_OAUTH: '0' }, undefined, 'unsupported'], [undefined, undefined, 'unavailable'],
  ]) {
    assert.deepEqual(await pocketAgyQuota(agy, env, methodId, active, exec), { kind });
  }
  for (const command of ['agy', '/opt/bin/other', 'C:\\cli\\agy.cmd']) {
    assert.deepEqual(await pocketAgyQuota({ ...agy, command }, oauth, undefined, active, exec), { kind: 'unsupported' });
  }
  assert.equal(log.length, 0);
  assert.deepEqual(await pocketAgyQuota(agy, oauth, undefined, active, exec), { kind: 'unsupported' });
  assert.deepEqual(log.map(a => a.args), [['--version'], ['usage', '--help']]);
  for (const version of ['1.5.21', '1.4.99', 'unknown']) {
    const calls = [];
    const result = await pocketAgyQuota(agy, oauth, undefined, active, cli('', { version, log: calls }));
    assert.deepEqual(result, { kind: 'unsupported' });
    assert.deepEqual(calls.map(a => a.args), [['--version']]);
  }
});

test('AGY: reject ambiguous, malformed and disabled data, including TUI and generic session output', async () => {
  const output = ok([{ buckets: [
    { window: 'weekly', remaining_fraction: -1 }, { window: '5h', remaining_fraction: '0.5' },
    { window: 'weekly', disabled: true, remaining_fraction: 0.5 },
    { window: '5h', remaining_amount: -1 }, { window: '5h', remaining_fraction: 0.5, remaining_amount: 3 },
    { window: 'unknown', remaining_fraction: 1 },
  ] }]);
  for (const value of [output, 'Weekly: 10%', '{', '{}', 'null', ok([]),
    JSON.stringify({ status: 'SUCCESS', usage: { tokens: 1000 }, response: '99% left' })]) {
    assert.deepEqual(await pocketAgyQuota(agy, oauth, undefined, active, cli(value)), { kind: 'unavailable' });
  }
  const failure = cli('', { error: { code: 1 }, stderr: 'Error: Please sign in to view account usage.' });
  assert.deepEqual(await pocketAgyQuota(agy, oauth, undefined, active, failure), { kind: 'signed-out' });
});

test('AGY: ignore delayed success and sign-in failures after the owner changed', async () => {
  const sample = ok([{ buckets: [{ id: '3p-5h', window: '5h', remaining_fraction: 0 }] }]);
  for (const error of [null, { code: 1 }]) {
    let current = true;
    const exec = cli(sample, { error, stderr: 'Error: Please sign in to view account usage.' });
    const delayed = (file, argv, options, done) => {
      if (argv[1] === '--json') current = false;
      return exec(file, argv, options, done);
    };
    assert.deepEqual(await pocketAgyQuota(agy, oauth, undefined, () => current, delayed), { kind: 'unavailable' });
    assert.equal(current, false);
  }
});

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  const path = new URL('../' + root + '/lib/vendor/agent-backends/agent-backends.mjs', import.meta.url);
  const bundle = readFileSync(path, 'utf8');
  // Exercise the actual patch against both vendored baselines, also after regeneration.
  const source = bundle.includes('function pocketClaudeQuota(') ? bundle : patchCliQuota(bundle);
  function slice(start, end) {
    const at = source.indexOf(start), to = source.indexOf(end, at);
    assert.ok(at >= 0 && to > at, start);
    return source.slice(at, to);
  }
  const helpers = slice('function pocketQuotaReset(', 'function authSourceLabel(');
  const plain = value => JSON.parse(JSON.stringify(value));

  test(root + ': vendor patch targets the real Claude Query and refuses stale or retired instances', async () => {
    assert.ok(helpers.includes(pocketClaudeQuota.toString()));
    assert.ok(helpers.includes(pocketAgyQuota.toString()));
    assert.throws(() => patchCliQuota(source), /already applied/);
    assert.throws(() => patchCliQuota('unknown'), /Review Pocket/);
    const code = helpers + '\n({' + slice('inventory: () => inventory2.read(),', 'permissions: {') + '})';
    const context = { disposing: false, status: 'idle', run: {}, auth: {}, authPlan: first, retired: new Set(), setTimeout, clearTimeout };
    let calls = 0;
    context.run.query = { [method]() {
      calls++;
      return { rate_limits_available: true, rate_limits: { five_hour: { utilization: 80 } } };
    } };
    const capability = runInNewContext(code, context).accountQuota;
    assert.equal(calls, 0);
    context.auth.reconnecting = true;
    assert.deepEqual(plain(await capability.read()), { kind: 'unavailable' });
    assert.equal(calls, 0);
    context.auth.reconnecting = false;
    assert.equal((await capability.read()).buckets[0].windows[0].utilization, 0.8);
    const pending = capability.read();
    context.retired.add(context.run);
    assert.deepEqual(plain(await pending), { kind: 'unavailable' });
    assert.deepEqual(plain(await capability.read()), { kind: 'unavailable' });
    assert.equal(calls, 2);
  });

  test(root + ': AGY reauthentication selects the replacement connection and discards delayed replies', async () => {
    const code = helpers + '\n({' + slice('...agy && backendId === "acp:agy"', '// Startup confirms which servers') + '})';
    const log = [];
    const env = { ...oauth, HOME: '/account/replacement' };
    const context = {
      backendId: 'acp:agy', agy: true, launch: { ...agy, env: { HOME: '/stale' } },
      connection: { alive: true }, disposed: () => false, authentication: { busy: false },
      discovery: { connections: new Map() }, agyQuotaMethod: 'oauth-personal', pocketAgentEnvironment: env => env,
      execFile3: cli(ok([{ buckets: [{ id: 'gemini-5h', window: '5h', remaining_fraction: 0.75 }] }]), { log }),
    };
    context.discovery.connections.set(context.connection, { env: oauth });
    const cap = runInNewContext(code, context).accountQuota;
    assert.equal(log.length, 0);
    const pending = cap.read();
    context.connection = { alive: true };
    context.discovery.connections.set(context.connection, { env });
    assert.deepEqual(plain(await pending), { kind: 'unavailable' });
    assert.equal(log.length, 1);
    assert.equal((await cap.read()).buckets[0].windows[0].utilization, 0.25);
    assert.equal(log.at(-1).options.env, env);
    const late = cap.read();
    await Promise.resolve();
    context.agyQuotaMethod = 'none';
    assert.deepEqual(plain(await late), { kind: 'unavailable' });
    assert.deepEqual(plain(await cap.read()), { kind: 'signed-out' });
    context.authentication.busy = true;
    assert.deepEqual(plain(await cap.read()), { kind: 'unavailable' });
    assert.equal(runInNewContext(code, { ...context, backendId: 'acp:custom' }).accountQuota, undefined);
  });
}

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  const lib = new URL('../' + root + '/lib/', import.meta.url);
  const { AgentHub } = await import(new URL('agents/hub.js', lib));
  const { createAgentCommands, runAgentCommand } = await import(new URL('agents/commands.js', lib));
  for (const backendId of ['claude', 'acp:agy', 'acp:other']) {
    test(root + ': live ' + backendId + ' quota is opt-in and cannot cross an account change', async t => {
      const dataRoot = mkdtempSync(join(tmpdir(), 'cli-quota-'));
      let count = 0;
      const reading = Promise.withResolvers();
      const started = Promise.withResolvers();
      const snapshot = { kind: 'ok', buckets: [{ label: '#1', windows: [{ name: 'five_hour', utilization: .2 }] }] };
      const backend = id => ({ id, open: async () => ({
        ref: { backendId: id, sessionId: 's' }, cwd: dataRoot, status: 'idle',
        subscribe: () => () => {}, history: async () => [], dispose: async () => {},
        submit: () => assert.fail('quota must not submit'),
        capabilities: { accountQuota: { async read() {
          if (++count === 1) return snapshot;
          started.resolve();
          return reading.promise;
        } } },
      }) });
      const host = new AgentHub({ dataRoot, load: async () => ({
        ACP_PRESETS: ['agy', 'other'].map(key => ({ key, command: key, args: ['acp'] })),
        useClaudeSdkModule() {}, claudeBackend: backend('claude'), codexBackend: backend('codex'),
        createAcpBackend: spec => backend('acp:' + spec.key),
      }) });
      t.after(async () => { await host.dispose(); rmSync(dataRoot, { recursive: true, force: true }); });
      const key = await host.start({ backendId, target: { kind: 'create', cwd: dataRoot } });
      const commands = createAgentCommands(host);
      const { instanceId, capabilities } = await host.view(key);
      const query = () => runAgentCommand(commands, { op: 'account-quota', key, instanceId });
      assert.equal(count, 0);
      if (backendId === 'acp:other') {
        assert.equal(capabilities.accountQuota, undefined);
        assert.deepEqual((await query()).result, { kind: 'unsupported' });
        assert.equal(count, 0);
        return;
      }
      assert.equal(capabilities.accountQuota, true);
      assert.deepEqual((await query()).result, snapshot);
      const pending = query();
      await started.promise;
      // Even a failed key change can leave the previous account binding stale.
      await host.useApiKey(backendId, 'missing').catch(() => {});
      reading.resolve(snapshot);
      assert.deepEqual((await pending).result, { kind: 'unavailable' });
      assert.deepEqual((await host.view(key)).submissions, []);
      assert.equal(count, 2);
    });
  }
}
