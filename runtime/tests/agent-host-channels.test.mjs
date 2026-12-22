// Model channels against the vendored dsh-TUI stores and a fake pi package on
// PATH, in a temporary home: no real agent, credential, key or network.
import assert from 'node:assert/strict';
import { createServer } from 'node:http';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { createAgentCommands, runAgentCommand } from '../agent-host/lib/agents/commands.js';
import { AgentHub } from '../agent-host/lib/agents/hub.js';

const vendor = await import('../agent-host/lib/vendor/agent-backends/agent-backends.mjs');
const KEY = 'dsh-test-key-0000000000wxyz';
const NEW_KEY = 'dsh-test-key-1111111111$new';
const OTHER = 'dsh-test-key-2222222222oooo';

// pi keeps credentials in <agent dir>/auth.json as { provider: { type, key } }, as pi 1.10.0 does.
const FAKE_SDK = `
import { existsSync, readFileSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
export const getAgentDir = () => process.env.PI_CODING_AGENT_DIR;
const file = () => join(getAgentDir(), 'auth.json');
const stored = () => existsSync(file()) ? JSON.parse(readFileSync(file(), 'utf8')) : {};
const store = data => writeFileSync(file(), JSON.stringify(data));
const PROVIDERS = [
  { id: 'deepseek', name: 'DeepSeek', auth: { apiKey: { name: 'DeepSeek API key',
    async login(interaction) { return { type: 'api_key', key: await interaction.prompt({ type: 'secret', message: 'Enter DeepSeek API key' }) }; } } } },
  { id: 'gateway', name: 'Gateway', auth: { apiKey: { name: 'Gateway API key', async login(interaction) {
    const key = await interaction.prompt({ type: 'secret', message: 'Enter Gateway API key' });
    await interaction.prompt({ type: 'text', message: 'Enter account ID' });
    return { type: 'api_key', key };
  } } } },
];
export const SettingsManager = { create: () => ({ getGlobalSettings: () => ({}), getHttpIdleTimeoutMs: () => 0, getOrCreateDeviceId: () => 'device' }) };
export const ModelRuntime = { async create() { return {
  getProviders: () => PROVIDERS,
  getProviderAuthStatus: id => ({ configured: Boolean(stored()[id]), source: 'stored' }),
  isUsingOAuth: () => false,
  async login(id, type, interaction) { const credential = await PROVIDERS.find(each => each.id === id).auth.apiKey.login(interaction); store({ ...stored(), [id]: credential }); },
  async refresh() {},
  async settleCredentialWrites() {},
  async listCredentials() { return Object.keys(stored()).map(providerId => ({ providerId })); },
  async logout(id) { const data = stored(); delete data[id]; store(data); },
}; } };
`;

function fixture(t, { piDirectory } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'agent-channels-'));
  const bin = join(root, 'bin');
  const agentDir = join(root, 'pi');
  mkdirSync(agentDir);
  // npm's global layout: the package beside the bin directory's shim (Windows) or symlink (POSIX).
  const pkg = join(bin, 'node_modules', '@earendil-works', 'pi-coding-agent');
  mkdirSync(join(pkg, 'dist', 'bundle'), { recursive: true });
  writeFileSync(join(pkg, 'package.json'), JSON.stringify({ name: '@earendil-works/pi-coding-agent', type: 'module', main: './dist/index.js' }));
  writeFileSync(join(pkg, 'dist', 'bundle', 'cli.js'), '', { mode: 0o755 });
  writeFileSync(join(pkg, 'dist', 'index.js'), FAKE_SDK);
  if (process.platform === 'win32') writeFileSync(join(bin, 'pi.cmd'), '@exit /b 95\r\n');
  else symlinkSync(join(pkg, 'dist', 'bundle', 'cli.js'), join(bin, 'pi'));
  const names = ['PATH', 'HOME', 'USERPROFILE', 'DSH_HOME', 'PI_CODING_AGENT_DIR'];
  const saved = Object.fromEntries(names.map(name => [name, process.env[name]]));
  Object.assign(process.env, { PATH: bin, HOME: join(root, 'home'), USERPROFILE: join(root, 'home'), DSH_HOME: join(root, 'dsh'), PI_CODING_AGENT_DIR: agentDir });
  const backend = id => ({ id, descriptor: { label: id }, async detect() { return { installed: true, auth: 'missing' }; } });
  const dataRoot = join(root, 'agents');
  const hub = new AgentHub({ dataRoot, load: async () => ({
    ...vendor, claudeBackend: backend('claude'), codexBackend: backend('codex'),
    ACP_PRESETS: [{ key: 'agy' }, { key: 'pi' }], createAcpBackend: spec => {
      const base = backend(`acp:${spec.key}`);
      if (spec.key !== 'pi' || piDirectory === undefined) return base;
      // Simulate acp:pi opening a session whose model catalog is the raw old
      // directory (pi models.json); the hub filters it against channel state.
      return { ...base, async open(target) {
        return {
          ref: { backendId: 'acp:pi', sessionId: target.sessionId ?? 'pi-live' }, cwd: agentDir, status: 'idle',
          capabilities: { models: {
            current() { return { model: piDirectory[0]?.id ?? null }; },
            async list() { return piDirectory; },
            async set({ model }) { return { model }; },
          } },
          history: async () => [], subscribe: () => () => {}, dispose: async () => {},
        };
      } };
    },
  }) });
  const commands = createAgentCommands(hub);
  t.after(async () => {
    await hub.dispose();
    for (const [name, value] of Object.entries(saved)) {
      if (value === undefined) delete process.env[name];
      else process.env[name] = value;
    }
    rmSync(root, { recursive: true, force: true });
  });
  const json = file => (existsSync(file) ? JSON.parse(readFileSync(file, 'utf8')) : undefined);
  const native = id => json(join(dataRoot, 'backends', id.replace(':', '-'), id === 'acp:agy' ? 'api-keys.json' : 'channels.json'));
  return {
    hub, native,
    piAuth: () => json(join(agentDir, 'auth.json')) ?? {},
    piModels: () => json(join(agentDir, 'models.json'))?.providers ?? {},
    token: ref => vendor.fileChannelTokens().read(ref),
    async run(message) {
      const reply = await runAgentCommand(commands, { id: 1, ...message });
      // A key goes up once and never comes back.
      assert.doesNotMatch(JSON.stringify(reply), /dsh-test-key/);
      return reply;
    },
  };
}

const DEEPSEEK = { name: 'DeepSeek', endpoints: { anthropic: 'https://api.deepseek.com/anthropic', openai: 'https://api.deepseek.com/' }, models: ['deepseek-chat'] };

test('a channel fits the agents its protocols reach; a one-route agent runs on it until it is turned off', async t => {
  const f = fixture(t);
  const created = await f.run({ op: 'channel-save', ...DEEPSEEK, key: KEY });
  assert.deepEqual(created.result.channel, { id: 'deepseek', name: 'DeepSeek', endpoints: { anthropic: 'https://api.deepseek.com/anthropic', openai: 'https://api.deepseek.com' },
    models: ['deepseek-chat'], keyTail: 'wxyz', fits: ['claude', 'acp:pi'], uses: [] });
  const gemini = await f.run({ op: 'channel-save', name: 'Gemini', endpoints: { gemini: '' }, key: OTHER });
  assert.deepEqual(gemini.result.channel.fits, ['acp:agy']);
  assert.equal((await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'codex', on: true })).error.code, 'channel-unfit');

  const on = await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'claude', on: true });
  assert.deepEqual(on.result.channel.uses, ['claude']);
  const row = f.native('claude').channels[0];
  assert.deepEqual([f.native('claude').active, row.baseUrl, row.env.ANTHROPIC_MODEL, f.token(row.tokenRef)],
    ['deepseek', 'https://api.deepseek.com/anthropic', 'deepseek-chat', KEY]);
  assert.deepEqual((await f.hub.list()).find(each => each.id === 'claude').apiKey, { id: 'deepseek', name: 'DeepSeek' });

  const off = await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'claude', on: false });
  assert.deepEqual(off.result.channel.uses, []);
  assert.deepEqual(f.native('claude'), { channels: [] });

  // As the backend list last detected them, with independent OAuth and runtime metadata.
  await f.hub.list();
  const listed = await f.run({ op: 'channels' });
  assert.deepEqual(listed.result.targets.map(({ backend, label, installed, mode, account, active, nativeProtocol, gatewayActive, liveCount }) => ({
    backend, label, installed, mode, account, active, nativeProtocol, gatewayActive, liveCount,
  })), [
    { backend: 'claude', label: 'claude', installed: true, mode: 'one', account: 'missing', active: null, nativeProtocol: 'anthropic', gatewayActive: false, liveCount: 0 },
    { backend: 'codex', label: 'codex', installed: true, mode: 'one', account: 'missing', active: null, nativeProtocol: 'responses', gatewayActive: false, liveCount: 0 },
    { backend: 'acp:agy', label: 'acp:agy', installed: true, mode: 'one', account: 'missing', active: null, nativeProtocol: 'gemini', gatewayActive: false, liveCount: 0 },
    { backend: 'acp:pi', label: 'acp:pi', installed: true, mode: 'many', account: 'missing', active: null, nativeProtocol: 'multi', gatewayActive: false, liveCount: 0 },
  ]);
  assert.ok(listed.result.targets.every(t => ['ok', 'missing', 'unknown'].includes(t.oauth)));
});

test('pi holds a channel as its own provider key or as a custom endpoint, and lets either go', async t => {
  const f = fixture(t);
  await f.run({ op: 'channel-save', ...DEEPSEEK, piProvider: 'deepseek', key: KEY });
  const on = await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'acp:pi', on: true });
  assert.deepEqual(on.result.channel.uses, ['acp:pi']);
  assert.deepEqual(f.piAuth(), { deepseek: { type: 'api_key', key: KEY } });
  assert.deepEqual(f.piModels(), {});
  await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'acp:pi', on: false });
  assert.deepEqual(f.piAuth(), {});

  // A provider whose sign-in wants more than the key does not take it, and no longer fits.
  await f.run({ op: 'channel-save', name: 'Gateway', endpoints: {}, piProvider: 'gateway', key: OTHER });
  assert.equal((await f.run({ op: 'channel-use', channelId: 'gateway', backend: 'acp:pi', on: true })).error.code, 'channel-unfit');
  assert.deepEqual(f.piAuth(), {});
  assert.deepEqual((await f.run({ op: 'channels' })).result.channels.find(each => each.id === 'gateway').fits, []);

  await f.run({ op: 'channel-save', name: 'Relay', endpoints: { responses: 'https://relay.example.com/v1' }, models: ['m1', 'm2'], key: OTHER });
  assert.deepEqual((await f.run({ op: 'channel-use', channelId: 'relay', backend: 'acp:pi', on: true })).result.channel.uses, ['acp:pi']);
  assert.deepEqual(f.piModels()['dsh-go-relay'], { name: 'Relay', baseUrl: 'https://relay.example.com/v1', api: 'openai-responses', apiKey: OTHER,
    models: [{ id: 'm1' }, { id: 'm2' }] });
  await f.run({ op: 'channel-use', channelId: 'relay', backend: 'acp:pi', on: false });
  assert.deepEqual(f.piModels(), {});
});

test('a changed key reaches every agent that uses the channel', async t => {
  const f = fixture(t);
  await f.run({ op: 'channel-save', ...DEEPSEEK, piProvider: 'deepseek', key: KEY });
  await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'claude', on: true });
  await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'acp:pi', on: true });
  const edited = await f.run({ op: 'channel-save', channelId: 'deepseek', ...DEEPSEEK, models: ['deepseek-reasoner'], piProvider: 'deepseek', key: NEW_KEY });
  assert.deepEqual([edited.result.channel.uses, edited.result.channel.keyTail], [['claude', 'acp:pi'], '$new']);
  const row = f.native('claude').channels[0];
  assert.deepEqual([f.token(row.tokenRef), row.env.ANTHROPIC_MODEL], [NEW_KEY, 'deepseek-reasoner']);
  // pi reads `$` as the start of a variable reference.
  assert.deepEqual(f.piAuth(), { deepseek: { type: 'api_key', key: NEW_KEY.replace('$', '$$$$') } });
});

test('removing a channel takes it out of every agent first', async t => {
  const f = fixture(t);
  await f.run({ op: 'channel-save', name: 'OpenAI', endpoints: { responses: 'https://api.openai.com/v1' }, models: ['gpt-5.5'], key: KEY });
  await f.run({ op: 'channel-use', channelId: 'openai', backend: 'codex', on: true });
  assert.deepEqual((await f.run({ op: 'channel-use', channelId: 'openai', backend: 'acp:pi', on: true })).result.channel.uses, ['codex', 'acp:pi']);
  assert.deepEqual(await f.run({ op: 'channel-remove', channelId: 'openai' }), { ok: true, result: {} });
  assert.deepEqual([f.native('codex'), f.piModels()], [{ channels: [] }, {}]);
  assert.equal(f.token('CHANNEL_DSH_GO_CHANNEL_OPENAI_TOKEN'), undefined);
  assert.deepEqual((await f.run({ op: 'channels' })).result.channels, []);
  assert.equal((await f.run({ op: 'channel-remove', channelId: 'openai' })).error.code, 'unknown-channel');
});

test('keys saved through the older ops become channels, one per service and key, and those ops still work', async t => {
  const f = fixture(t);
  await f.run({ op: 'api-key-save', backend: 'claude', name: 'DeepSeek', baseUrl: 'https://api.deepseek.com/anthropic', key: KEY, model: 'deepseek-chat' });
  await f.run({ op: 'api-key-save', backend: 'acp:pi', name: 'DS', baseUrl: 'https://api.deepseek.com', key: KEY, model: 'deepseek-chat, deepseek-reasoner' });
  await f.run({ op: 'api-key-save', backend: 'acp:agy', name: 'Gemini', key: OTHER });
  await f.run({ op: 'api-key-use', backend: 'acp:agy', keyId: null });
  await f.run({ op: 'channel-save', name: 'Kimi', endpoints: { anthropic: 'https://api.moonshot.cn/anthropic' }, models: ['kimi-k2'], key: OTHER });
  await f.run({ op: 'channel-dsh', channelId: 'kimi', route: 'kimi' });

  const listed = (await f.run({ op: 'channels' })).result.channels;
  assert.deepEqual(listed, [
    { id: 'kimi', name: 'Kimi', endpoints: { anthropic: 'https://api.moonshot.cn/anthropic' }, models: ['kimi-k2'], keyTail: 'oooo', dsh: 'kimi', fits: ['claude', 'acp:pi'], uses: [] },
    { id: 'deepseek', piModelProvider: 'dsh-go-ds', name: 'DeepSeek', endpoints: { anthropic: 'https://api.deepseek.com/anthropic', openai: 'https://api.deepseek.com' },
      models: ['deepseek-chat', 'deepseek-reasoner'], keyTail: 'wxyz', fits: ['claude', 'acp:pi'], uses: ['claude', 'acp:pi'] },
    { id: 'gemini', name: 'Gemini', endpoints: { gemini: '' }, models: [], keyTail: 'oooo', fits: ['acp:agy'], uses: [] },
  ]);
  // Listing again adopts nothing more.
  assert.deepEqual((await f.run({ op: 'channels' })).result.channels, listed);

  // The older ops change what the channel reports, and a change to the channel reaches the row they made.
  await f.run({ op: 'api-key-use', backend: 'claude', keyId: null });
  await f.run({ op: 'channel-save', channelId: 'deepseek', name: 'DeepSeek', endpoints: listed[1].endpoints, models: ['deepseek-chat'], key: NEW_KEY });
  assert.deepEqual((await f.run({ op: 'api-keys', backend: 'acp:pi' })).result.keys, [{ id: 'ds', name: 'DeepSeek', baseUrl: 'https://api.deepseek.com',
    api: 'openai-completions', model: 'deepseek-chat', keyTail: '$new' }]);
  assert.deepEqual((await f.run({ op: 'channels' })).result.channels[1].uses, ['acp:pi']);
});

test('frames are checked at the edge', async t => {
  const f = fixture(t);
  const save = fields => f.run({ op: 'channel-save', name: 'Relay', endpoints: { openai: 'https://relay.example.com' }, key: KEY, ...fields });
  assert.equal((await save({ endpoints: { openai: 'http://relay.example.com' } })).error.code, 'api-key-url-invalid');
  assert.equal((await save({ endpoints: { grpc: 'https://relay.example.com' } })).error.code, 'bad-request');
  assert.equal((await save({ key: 'two words' })).error.code, 'api-key-invalid');
  assert.equal((await save({ key: undefined })).error.code, 'bad-request');
  assert.equal((await save({})).ok, true);
  assert.equal((await save({ name: 'relay' })).error.code, 'bad-request');
  assert.equal((await f.run({ op: 'channel-use', channelId: 'nope', backend: 'claude', on: true })).error.code, 'unknown-channel');
  assert.equal((await f.run({ op: 'channel-use', channelId: 'relay', backend: 'acp:opencode', on: true })).error.code, 'bad-request');
  assert.equal((await f.run({ op: 'channel-dsh', channelId: 'relay', route: 5 })).error.code, 'bad-request');
});

test('a service is asked which models it serves, with the key typed or the saved one', async t => {
  const f = fixture(t);
  const seen = [];
  const server = createServer((request, response) => {
    seen.push([request.url, request.headers.authorization ?? request.headers['x-api-key'] ?? request.headers['x-goog-api-key']]);
    const answer = {
      '/v1/models': request.headers.authorization === `Bearer ${KEY}` && { data: [{ id: 'b-model' }, { id: 'a-model' }, { id: 'b-model' }] },
      '/claude/v1/models?limit=1000': request.headers.authorization === `Bearer ${KEY}` && { data: [{ id: 'claude-like' }] },
      '/google/models?pageSize=1000': { models: [
        { name: 'models/gemini-chat', supportedGenerationMethods: ['generateContent'] }, { name: 'models/embedder', supportedGenerationMethods: ['embedContent'] }] },
      '/empty/models': { data: [] },
    }[request.url];
    response.writeHead(answer ? 200 : answer === false ? 401 : 404, { 'content-type': 'application/json' }).end(JSON.stringify(answer || {}));
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  t.after(() => server.close());
  const base = `http://127.0.0.1:${server.address().port}`;
  const ask = fields => f.run({ op: 'channel-models', ...fields });

  assert.deepEqual((await ask({ endpoints: { openai: `${base}/v1` }, key: KEY })).result, { models: ['a-model', 'b-model'] });
  // A service speaking Anthropic's protocol that wants a bearer is asked a second time.
  assert.deepEqual((await ask({ endpoints: { anthropic: `${base}/claude` }, key: KEY })).result, { models: ['claude-like'] });
  assert.deepEqual(seen.slice(-2), [['/claude/v1/models?limit=1000', KEY], ['/claude/v1/models?limit=1000', `Bearer ${KEY}`]]);
  assert.deepEqual((await ask({ endpoints: { gemini: `${base}/google` }, key: KEY })).result, { models: ['gemini-chat'] });
  // The first address that lists anything answers.
  assert.deepEqual((await ask({ endpoints: { anthropic: `${base}/none`, openai: `${base}/v1` }, key: KEY })).result, { models: ['a-model', 'b-model'] });

  for (const [fields, detail] of [
    [{ endpoints: { openai: `${base}/v1` }, key: OTHER }, 'HTTP 401'],
    [{ endpoints: { openai: `${base}/none` }, key: KEY }, 'HTTP 404'],
    [{ endpoints: { openai: `${base}/empty` }, key: KEY }, 'no model list'],
  ]) {
    const { error } = await ask(fields);
    assert.deepEqual([error.code, error.message], ['models-unavailable', detail]);
  }
  assert.equal((await ask({ endpoints: { openai: `${base}/v1` } })).error.code, 'bad-request');

  // A saved channel is asked with its own key.
  await f.run({ op: 'channel-save', name: 'Relay', endpoints: { openai: `${base}/v1` }, models: ['a-model'], key: KEY });
  assert.deepEqual((await ask({ channelId: 'relay', endpoints: { openai: `${base}/v1` } })).result, { models: ['a-model', 'b-model'] });
  assert.equal((await ask({ channelId: 'nope', endpoints: { openai: `${base}/v1` } })).error.code, 'unknown-channel');
});

test('pi reasoning models are saved, read back, and marked only for the chosen ids', async t => {
  const f = fixture(t);
  const base = { name: 'Relay', endpoints: { responses: 'https://relay.example.com/v1' }, models: ['m1', 'm2', 'm3'], key: OTHER };
  const saved = await f.run({ op: 'channel-save', ...base, piReasoningModels: ['m1', 'm3'] });
  assert.deepEqual(saved.result.channel.piReasoningModels, ['m1', 'm3']);
  // The channels readback carries the new field too.
  const listed = (await f.run({ op: 'channels' })).result.channels.find(each => each.id === 'relay');
  assert.deepEqual(listed.piReasoningModels, ['m1', 'm3']);

  const thinkingLevelMap = { xhigh: 'xhigh', max: 'max' };
  // Enabling acp:pi marks only the chosen models; the rest carry no reasoning field.
  await f.run({ op: 'channel-use', channelId: 'relay', backend: 'acp:pi', on: true });
  assert.deepEqual(f.piModels()['dsh-go-relay'].models, [
    { id: 'm1', reasoning: true, thinkingLevelMap }, { id: 'm2' }, { id: 'm3', reasoning: true, thinkingLevelMap },
  ]);

  // An old client that omits the field keeps the ids still present in models.
  const trimmed = await f.run({ op: 'channel-save', channelId: 'relay', ...base, models: ['m1', 'm2'], key: OTHER });
  assert.deepEqual(trimmed.result.channel.piReasoningModels, ['m1']);
  assert.deepEqual(f.piModels()['dsh-go-relay'].models, [{ id: 'm1', reasoning: true, thinkingLevelMap }, { id: 'm2' }]);

  // An explicit empty list clears the marking.
  await f.run({ op: 'channel-save', channelId: 'relay', ...base, models: ['m1', 'm2'], piReasoningModels: [], key: OTHER });
  assert.deepEqual(f.piModels()['dsh-go-relay'].models, [{ id: 'm1' }, { id: 'm2' }]);

  // An id outside the model list is rejected.
  assert.equal((await f.run({ op: 'channel-save', channelId: 'relay', ...base, piReasoningModels: ['nope'], key: OTHER })).error.code, 'bad-request');
});

test('hub capabilities drop unchecked Pi directory models and setModel refuses them', async t => {
  // The raw old directory (pi models.json) still carries entries the channel no
  // longer checks, a channel that is not enabled for acp:pi, and an external login.
  const directory = [
    { id: 'dsh-go-relay/m1', label: 'm1' },
    { id: 'dsh-go-relay/m2', label: 'm2' },
    { id: 'dsh-go-relay/m3', label: 'm3' },
    { id: 'dsh-go-relay/org/model-v1', label: 'org/model-v1' },
    { id: 'dsh-go-beta/mx', label: 'mx' },
    { id: 'openai/gpt-external', label: 'gpt-external' },
  ];
  const f = fixture(t, { piDirectory: directory });
  await f.run({ op: 'channel-save', name: 'Relay', endpoints: { responses: 'https://relay.example.com/v1' }, models: ['m1', 'm2', 'org/model-v1'], key: OTHER });
  await f.run({ op: 'channel-use', channelId: 'relay', backend: 'acp:pi', on: true });
  // Beta serves models but is not enabled for acp:pi.
  await f.run({ op: 'channel-save', name: 'Beta', endpoints: { responses: 'https://beta.example.com/v1' }, models: ['mx'], key: OTHER });

  const key = await f.hub.start({ backendId: 'acp:pi', target: { kind: 'create', cwd: '/work' } });
  const caps = await f.hub.capabilities(key);
  // Checked relay models (including a slashed id) and the external login stay;
  // the unchecked relay model and the non-enabled beta model are filtered out.
  assert.deepEqual(caps.models.options.map(option => option.id), [
    'dsh-go-relay/m1', 'dsh-go-relay/m2', 'dsh-go-relay/org/model-v1', 'openai/gpt-external',
  ]);

  // setModel refuses the stale directory entries.
  assert.equal((await f.hub.setModel(key, 'dsh-go-relay/m3')).kind, 'refused');
  assert.equal((await f.hub.setModel(key, 'dsh-go-beta/mx')).kind, 'refused');
  // The active model can become unavailable while the ACP process is live.
  await f.run({ op: 'channel-save', channelId: 'relay', name: 'Relay',
    endpoints: { responses: 'https://relay.example.com/v1' }, models: ['m2', 'org/model-v1'] });
  const receipt = await f.hub.submit(key, { text: 'check', clientMessageId: 'disabled' });
  assert.equal(receipt.accepted, false);
  assert.match(receipt.reason, /enabled Pi channel model/);
  // Checked and external models are still selectable.
  assert.equal((await f.hub.setModel(key, 'dsh-go-relay/m2')).model, 'dsh-go-relay/m2');
  await f.hub.setModel(key, 'dsh-go-relay/org/model-v1');
  await f.hub.setModel(key, 'openai/gpt-external');
});

test('Pi endpoint to built-in login keeps the model selection scoped to the new provider', async t => {
  const ids = ['dsh-go-deepseek/deepseek-chat', 'deepseek/deepseek-chat', 'deepseek/unlisted', 'other/deepseek-chat'];
  const f = fixture(t, { piDirectory: ids.map(id => ({ id, label: id })) });
  await f.run({ op: 'channel-save', ...DEEPSEEK, key: KEY });
  await f.run({ op: 'channel-use', channelId: 'deepseek', backend: 'acp:pi', on: true });
  const key = await f.hub.start({ backendId: 'acp:pi', target: { kind: 'create', cwd: '/work' } });
  const visible = async () => (await f.hub.capabilities(key)).models.options.map(m => m.id);
  assert.ok((await visible()).includes(ids[0]));
  const updated = await f.run({ op: 'channel-save', channelId: 'deepseek', ...DEEPSEEK, piProvider: 'deepseek' });
  assert.equal(updated.result.channel.piModelProvider, 'deepseek');
  assert.deepEqual(await visible(), [ids[1], ids[3]]);
  for (const id of [ids[0], ids[2]]) assert.equal((await f.hub.setModel(key, id)).kind, 'refused');
  assert.equal((await f.hub.setModel(key, ids[1])).model, ids[1]);
});
