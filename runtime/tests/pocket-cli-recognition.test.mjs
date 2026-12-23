// Local CLI detection against synthetic credential/config fixtures only.
// No real home, authorization file, key or network is touched.
import assert from 'node:assert/strict';
import { chmodSync, mkdirSync, mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';

const mirrors = [
  {
    name: 'agent-host',
    installed: (await import('../agent-host/lib/agents/login.js')).anyAgentInstalled,
    oauth: await import('../agent-host/lib/agents/oauth-detect.js'),
    Hub: (await import('../agent-host/lib/agents/hub.js')).AgentHub,
  },
  {
    name: 'bridge',
    installed: (await import('../bridge/dsh-go-bridge/lib/agents/login.js')).anyAgentInstalled,
    oauth: await import('../bridge/dsh-go-bridge/lib/agents/oauth-detect.js'),
    Hub: (await import('../bridge/dsh-go-bridge/lib/agents/hub.js')).AgentHub,
  },
];

function writeJson(file, value) {
  mkdirSync(dirname(file), { recursive: true });
  writeFileSync(file, JSON.stringify(value));
}

function makeHome(t) {
  const root = mkdtempSync(join(tmpdir(), 'pocket-cli-recognition-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const home = join(root, 'home');
  mkdirSync(home, { recursive: true });
  return { root, home };
}

for (const { name, oauth } of mirrors) {
  test(`${name}: Qwen official OAuth/subscription is distinct from Token Plan/API config`, t => {
    const { root, home } = makeHome(t);
    const env = { HOME: home, USERPROFILE: home };
    const qwenDir = join(home, '.qwen');
    const creds = join(qwenDir, 'oauth_creds.json');
    const subscription = join(qwenDir, 'subscription_credentials.json');
    const settings = join(qwenDir, 'settings.json');

    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env }), false);

    // Old minimal fixture stays accepted; malformed or partial files do not.
    writeJson(creds, { access_token: 'synthetic-access' });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'ok');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env }), true);
    writeJson(creds, {});
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    writeJson(creds, { refresh_token: 'synthetic', token_type: 'Bearer', expiry_date: 1000 });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    writeJson(creds, { access_token: 'synthetic', refresh_token: '', token_type: 'Bearer', expiry_date: 1000 });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    writeJson(creds, {
      access_token: 'synthetic',
      refresh_token: 'synthetic-refresh',
      token_type: 'Bearer',
      expiry_date: Date.now() + 60_000,
    });
    assert.deepEqual(oauth.detectOAuth('acp:qwen', { home, env }), { status: 'ok', detail: 'oauth-file' });

    // Subscription credentials (Qwen Code 0.30.6) are official account auth.
    rmSync(creds, { force: true });
    writeJson(subscription, {
      revision: 'rev-1',
      baseUrl: 'https://auth.qwen.ai',
      clientId: 'qwen-code-cli',
      tokens: {
        access_token: 'synthetic-access',
        refresh_token: 'synthetic-refresh',
        token_type: 'Bearer',
        scope: '',
        expires_in: 3600,
        expiresAt: Date.now() + 3_600_000,
      },
    });
    assert.deepEqual(oauth.detectOAuth('acp:qwen', { home, env }), { status: 'ok', detail: 'oauth-file' });
    writeJson(subscription, {
      revision: 'rev-1',
      baseUrl: 'https://evil.example.invalid',
      clientId: 'qwen-code-cli',
      tokens: { access_token: 'synthetic', refresh_token: 'synthetic' },
    });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    writeJson(subscription, {
      revision: 'rev-1',
      baseUrl: 'https://auth.qwen.ai',
      clientId: 'qwen-code-cli',
      tokens: {},
    });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    rmSync(subscription, { force: true });

    // Token Plan / API key config in settings.json or env: configured, not OAuth.
    const tokenPlanSettings = {
      modelProviders: {
        openai: [{
          id: 'qwen3.8-max',
          baseUrl: 'https://token-plan.maas.qianwenaiapi.com/compatible-mode/v1',
          envKey: 'QWENCLOUD_TOKEN_PLAN_API_KEY',
        }],
      },
      env: { QWENCLOUD_TOKEN_PLAN_API_KEY: 'synthetic-qwen-token-plan-key' },
      security: { auth: { selectedType: 'openai' } },
      model: { name: 'qwen3.8-max' },
    };
    writeJson(settings, tokenPlanSettings);
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env }), true);
    assert.doesNotMatch(JSON.stringify(oauth.detectOAuth('acp:qwen', { home, env })), /synthetic-qwen-token-plan-key/);

    // Selecting Qwen OAuth without real credentials is not configured.
    writeJson(settings, { security: { auth: { selectedType: 'qwen-oauth' } } });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env }), false);

    // API key under security.auth.apiKey and env-only OpenAI-compatible selection.
    writeJson(settings, { security: { auth: { selectedType: 'openai', apiKey: 'synthetic-settings-key' } } });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env }), true);
    rmSync(settings, { force: true });
    const envApi = {
      HOME: home,
      USERPROFILE: home,
      OPENAI_API_KEY: 'synthetic-env-key',
      OPENAI_BASE_URL: 'https://example.invalid/v1',
      OPENAI_MODEL: 'qwen-synthetic',
    };
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env: envApi }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env: envApi }), true);
    const envTokenPlan = { HOME: home, USERPROFILE: home, QWENCLOUD_TOKEN_PLAN_API_KEY: 'synthetic-plan-key' };
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env: envTokenPlan }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env: envTokenPlan }), true);
    assert.equal(oauth.detectCliConfig('acp:qwen', { home, env: { HOME: home, USERPROFILE: home, QWEN_OAUTH: '1' } }), false);

    // QWEN_HOME relocates the credential directory, as the CLI does.
    const custom = join(root, 'qwen-custom');
    writeJson(join(custom, 'oauth_creds.json'), { access_token: 'synthetic-access' });
    assert.equal(oauth.detectOAuth('acp:qwen', { home, env: { ...env, QWEN_HOME: custom } }).status, 'ok');
  });

  test(`${name}: Pi account OAuth and API-key config are distinguished`, t => {
    const { root, home } = makeHome(t);
    const agentDir = join(home, '.pi', 'agent');
    const env = { HOME: home, USERPROFILE: home, PI_CODING_AGENT_DIR: agentDir };
    const auth = join(agentDir, 'auth.json');

    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), false);

    writeJson(auth, {
      anthropic: {
        type: 'oauth',
        access: 'synthetic-access',
        refresh: 'synthetic-refresh',
        expires: Date.now() + 60_000,
      },
    });
    assert.deepEqual(oauth.detectOAuth('acp:pi', { home, env }), { status: 'ok', detail: 'anthropic' });
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), true);

    // The old minimal OAuth fixture stays accepted (existing regression).
    writeJson(auth, { anthropic: { type: 'oauth', access: 'synthetic-access' } });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'ok');

    // API-key credential only: configured but never official OAuth.
    writeJson(auth, { deepseek: { type: 'api_key', key: 'synthetic-pi-api-key' } });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), true);
    assert.doesNotMatch(JSON.stringify(oauth.detectOAuth('acp:pi', { home, env })), /synthetic-pi-api-key/);

    writeJson(auth, {
      anthropic: { type: 'oauth', access: 'synthetic-access', refresh: 'synthetic-refresh', expires: Date.now() + 60_000 },
      deepseek: { type: 'api_key', key: 'synthetic-pi-api-key' },
    });
    assert.deepEqual(oauth.detectOAuth('acp:pi', { home, env }), { status: 'ok', detail: 'anthropic' });
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), true);

    // Malformed auth entries (Pi 1.10 ReadOnlyAuthStorage rejects the file).
    writeJson(auth, { anthropic: { type: 'oauth' } });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), false);
    writeJson(auth, { anthropic: { type: 'oauth', access: 'synthetic', refresh: 'synthetic' } });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    writeJson(auth, { anthropic: 'oauth' });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), false);
    rmSync(auth, { force: true });

    // Environment API keys are config, not account OAuth.
    const envApi = { HOME: home, USERPROFILE: home, PI_CODING_AGENT_DIR: agentDir, ANTHROPIC_API_KEY: 'synthetic-env-key' };
    assert.equal(oauth.detectOAuth('acp:pi', { home, env: envApi }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env: envApi }), true);
    const envOAuthStyle = {
      HOME: home, USERPROFILE: home, PI_CODING_AGENT_DIR: agentDir, ANTHROPIC_OAUTH_TOKEN: 'synthetic-env-token',
    };
    assert.equal(oauth.detectOAuth('acp:pi', { home, env: envOAuthStyle }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env: envOAuthStyle }), true);

    // models.json custom provider is CLI config too.
    writeJson(join(agentDir, 'models.json'), {
      providers: { local: { baseUrl: 'http://127.0.0.1:1234/v1', models: [{ id: 'synthetic-model' }] } },
    });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), true);
    rmSync(join(agentDir, 'models.json'), { force: true });

    // Legacy migration shapes: oauth.json (account) and settings.apiKeys (API).
    writeJson(join(agentDir, 'oauth.json'), {
      openai: { access: 'synthetic-access', refresh: 'synthetic-refresh', expires: Date.now() + 60_000 },
    });
    assert.deepEqual(oauth.detectOAuth('acp:pi', { home, env }), { status: 'ok', detail: 'openai' });
    rmSync(join(agentDir, 'oauth.json'), { force: true });
    writeJson(join(agentDir, 'settings.json'), { apiKeys: { deepseek: 'synthetic-legacy-key' } });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env }).status, 'missing');
    assert.equal(oauth.detectCliConfig('acp:pi', { home, env }), true);
    rmSync(join(agentDir, 'settings.json'), { force: true });

    // PI_CODING_AGENT_DIR relocates the agent directory.
    const custom = join(root, 'pi-custom');
    writeJson(join(custom, 'auth.json'), { anthropic: { type: 'oauth', access: 'synthetic', refresh: 'synthetic', expires: 1 } });
    assert.equal(oauth.detectOAuth('acp:pi', { home, env: { ...env, PI_CODING_AGENT_DIR: custom } }).status, 'ok');
  });
}

function makeExecutable(dir, name) {
  mkdirSync(dir, { recursive: true });
  const file = join(dir, name);
  writeFileSync(file, '#!/bin/sh\nexit 0\n');
  chmodSync(file, 0o755);
  return file;
}

for (const { name, Hub, installed } of mirrors) {
  test(`${name}: one terminal ACP executable is enough to enable DSH peers before opening the hub`, t => {
    const { root } = makeHome(t);
    const original = process.env.PATH;
    t.after(() => { process.env.PATH = original; });
    for (const command of ['kiro-cli', 'perch', 'devin']) {
      const bin = join(root, command);
      process.env.PATH = bin;
      assert.equal(installed(root), false);
      makeExecutable(bin, process.platform === 'win32' ? `${command}.exe` : command);
      assert.equal(installed(root), true, command);
    }
  });

  test(`${name}: list exposes cliConfigured without faking OAuth/auth and checks new ACP installs`, async t => {
    const { root, home } = makeHome(t);
    const bin = join(root, 'bin');
    const agentDir = join(home, '.pi', 'agent');
    const qwenDir = join(home, '.qwen');
    const dataRoot = join(root, 'agents');
    const names = ['HOME', 'USERPROFILE', 'PI_CODING_AGENT_DIR', 'QWEN_HOME', 'DSH_HOME', 'PATH',
      'CLAUDE_CONFIG_DIR', 'CODEX_HOME', 'XDG_DATA_HOME'];
    const saved = Object.fromEntries(names.map(key => [key, process.env[key]]));
    t.after(() => {
      for (const [key, value] of Object.entries(saved)) {
        if (value === undefined) delete process.env[key];
        else process.env[key] = value;
      }
    });
    Object.assign(process.env, {
      HOME: home,
      USERPROFILE: home,
      PI_CODING_AGENT_DIR: agentDir,
      QWEN_HOME: qwenDir,
      DSH_HOME: join(root, 'dsh'),
      PATH: bin,
      CLAUDE_CONFIG_DIR: join(root, 'claude'),
      CODEX_HOME: join(root, 'codex'),
      XDG_DATA_HOME: join(root, 'xdg'),
    });
    const backend = id => ({
      id,
      descriptor: { label: id },
      async detect() { return { installed: true, auth: 'missing' }; },
      async open() { throw new Error('sessions are not used in this test'); },
    });
    const module = {
      claudeBackend: backend('claude'),
      codexBackend: backend('codex'),
      ACP_PRESETS: [
        { key: 'pi', label: 'Pi', command: 'pi-acp', args: [], hint: 'Install Pi and its ACP adapter.' },
        { key: 'qwen', label: 'Qwen Code', command: 'qwen', args: ['--experimental-acp'], hint: 'Install Qwen Code.' },
      ],
      createAcpBackend: spec => backend(`acp:${spec.key}`),
    };
    const hub = new Hub({ dataRoot, load: async () => module });
    t.after(() => hub.dispose());
    const rowOf = (rows, id) => rows.find(row => row.id === id);

    writeJson(join(qwenDir, 'settings.json'), {
      modelProviders: {
        openai: [{
          id: 'qwen3.8-max',
          baseUrl: 'https://token-plan.maas.qianwenaiapi.com/compatible-mode/v1',
          envKey: 'QWENCLOUD_TOKEN_PLAN_API_KEY',
        }],
      },
      env: { QWENCLOUD_TOKEN_PLAN_API_KEY: 'synthetic-qwen-token-plan-key' },
      security: { auth: { selectedType: 'openai' } },
      model: { name: 'qwen3.8-max' },
    });
    writeJson(join(agentDir, 'auth.json'), { deepseek: { type: 'api_key', key: 'synthetic-pi-api-key' } });

    let rows = await hub.list({ refresh: true });
    const qwen = rowOf(rows, 'acp:qwen');
    const pi = rowOf(rows, 'acp:pi');
    assert.equal(qwen.oauth, 'missing');
    assert.equal(qwen.auth, 'missing', 'API config must not become official auth');
    assert.equal(qwen.cliConfigured, true);
    assert.equal(pi.oauth, 'missing');
    assert.equal(pi.auth, 'missing', 'API key must not become official Pi account auth');
    assert.equal(pi.cliConfigured, true);
    assert.equal(qwen.installed, false, 'missing qwen binary is not installed');
    assert.equal(pi.installed, false, 'missing pi/pi-acp binaries are not installed');
    const listedText = JSON.stringify(rows);
    for (const secret of ['synthetic-qwen-token-plan-key', 'synthetic-pi-api-key', root, home]) {
      assert.equal(listedText.includes(secret), false);
    }

    // New ACP installation judgment: pi-acp needs both the adapter and the pi CLI.
    makeExecutable(bin, 'pi');
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:pi').installed, false, 'pi alone lacks pi-acp');
    rmSync(join(bin, 'pi'), { force: true });
    makeExecutable(bin, 'pi-acp');
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:pi').installed, false, 'pi-acp alone lacks pi');
    makeExecutable(bin, 'pi');
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:pi').installed, true);
    makeExecutable(bin, 'qwen');
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:qwen').installed, true);

    // Real account credentials set oauth=ok while auth stays the detector's official result.
    writeJson(join(agentDir, 'auth.json'), {
      anthropic: {
        type: 'oauth',
        access: 'synthetic-pi-access',
        refresh: 'synthetic-pi-refresh',
        expires: Date.now() + 60_000,
      },
    });
    writeJson(join(qwenDir, 'subscription_credentials.json'), {
      revision: 'rev-1',
      baseUrl: 'https://auth.qwen.ai',
      clientId: 'qwen-code-cli',
      tokens: {
        access_token: 'synthetic-qwen-access',
        refresh_token: 'synthetic-qwen-refresh',
        token_type: 'Bearer',
        scope: '',
        expires_in: 3600,
        expiresAt: Date.now() + 3_600_000,
      },
    });
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:pi').oauth, 'ok');
    assert.equal(rowOf(rows, 'acp:pi').auth, 'missing');
    assert.equal(rowOf(rows, 'acp:pi').cliConfigured, true);
    assert.equal(rowOf(rows, 'acp:qwen').oauth, 'ok');
    assert.equal(rowOf(rows, 'acp:qwen').auth, 'missing');
    assert.equal(rowOf(rows, 'acp:qwen').cliConfigured, true);
    assert.doesNotMatch(JSON.stringify(rows), /synthetic-(pi|qwen)-(access|refresh)/);
  });
}
