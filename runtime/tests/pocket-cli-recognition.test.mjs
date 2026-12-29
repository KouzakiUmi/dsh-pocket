// Local CLI detection against synthetic credential/config fixtures only.
// No real home, authorization file, key or network is touched.
import assert from 'node:assert/strict';
import { chmodSync, existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, unlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { test } from 'node:test';

const mirrors = [
  {
    name: 'agent-host',
    installed: (await import('../agent-host/lib/agents/login.js')).anyAgentInstalled,
    oauth: await import('../agent-host/lib/agents/oauth-detect.js'),
    kiro: await import('../agent-host/lib/agents/kiro-status.js'),
    Hub: (await import('../agent-host/lib/agents/hub.js')).AgentHub,
  },
  {
    name: 'bridge',
    installed: (await import('../bridge/dsh-go-bridge/lib/agents/login.js')).anyAgentInstalled,
    oauth: await import('../bridge/dsh-go-bridge/lib/agents/oauth-detect.js'),
    kiro: await import('../bridge/dsh-go-bridge/lib/agents/kiro-status.js'),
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

for (const { name, oauth, kiro } of mirrors) {
  test(`${name}: Kiro whoami parsing distinguishes account, API key, failure and old CLI output`, () => {
    const secret = 'synthetic-kiro-identity@example.invalid';
    const signedIn = {
      accountType: 'IamIdentityCenter', email: secret, region: 'us-east-1',
      startUrl: 'https://example.invalid/start',
    };
    assert.deepEqual(kiro.kiroOauthFromJson('{"account":null}'), { status: 'missing' });
    assert.deepEqual(kiro.kiroOauthFromJson(`${JSON.stringify(signedIn)}\n\nProfile:\nsynthetic-profile\narn:aws:fixture\n`),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson(JSON.stringify({ accountType: 'BuilderId', email: secret })),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson(JSON.stringify({ accountType: 'IAM Identity Center', userId: 'user-1' })),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson(
      '{"accountType":"IamIdentityCenter","region":"us-east-1","startUrl":"https://example.invalid"}',
    ), { status: 'ok', detail: 'cli-whoami' });
    // Kiro 3.14 under the probe's fail-closed proxy env: cached type/region, null identity.
    const proxyWhoami = {
      accountType: 'BuilderId', startUrl: null, region: 'us-east-1', email: null,
    };
    assert.deepEqual(kiro.kiroOauthFromJson(JSON.stringify(proxyWhoami)),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson(
      '{"accountType":"BuilderId","startUrl":"https://example.invalid/start","email":null}',
    ), { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson(JSON.stringify({ accountType: 'ApiKey' })),
      { status: 'missing', detail: 'api-key' });
    for (const output of [
      '', 'not json', '{}', '{"account":{}}', '{"accountType":"IamIdentityCenter"}',
      '{"accountType":"IamIdentityCenter","email":"   "}', '{"accountType":"unexpected","email":"x"}',
      '{"accountType":"IamIdentityCenter","region":"  ","startUrl":null,"email":null}',
      '{"accountType":"unexpected","region":"us-east-1"}',
      '{"accountType":"IamIdentityCenter","email":',
    ]) assert.deepEqual(kiro.kiroOauthFromJson(output), { status: 'unknown' }, output);
    assert.deepEqual(kiro.kiroOauthFromJson(
      '{"account":null,"accountType":"BuilderId","region":"us-east-1"}',
    ), { status: 'missing' });
    assert.deepEqual(kiro.kiroOauthFromText('Not logged in\n'), { status: 'missing' });
    assert.deepEqual(kiro.kiroOauthFromText('Authenticated with API key\n'), { status: 'missing', detail: 'api-key' });
    assert.deepEqual(kiro.kiroOauthFromText(`Logged in with Builder ID\nEmail: ${secret}\n`),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromText('Logged in with Builder ID\n'), { status: 'unknown' });
    assert.equal(JSON.stringify(kiro.kiroOauthFromJson(JSON.stringify(signedIn))).includes(secret), false);
  });

  test(`${name}: Perch, Devin and Kiro local credential probes do not leak or invent OAuth`, t => {
    const { root, home } = makeHome(t);
    const env = { HOME: home, USERPROFILE: home };

    assert.deepEqual(oauth.detectOAuth('acp:perch', { home, env }), { status: 'missing' });
    assert.equal(oauth.detectCliConfig('acp:perch', { home, env }), false);
    assert.deepEqual(oauth.detectOAuth('acp:perch', { home, env, platform: 'darwin' }).status, 'unknown');

    const perchFile = join(home, '.perch', 'cli-auth-session.json');
    const perchToken = 'synthetic-perch-access-secret-123';
    writeJson(perchFile, { accessToken: perchToken });
    const perchOk = oauth.detectOAuth('acp:perch', { home, env });
    assert.deepEqual(perchOk, { status: 'ok', detail: 'oauth-file' });
    assert.equal(oauth.detectCliConfig('acp:perch', { home, env }), true);
    assert.equal(JSON.stringify(perchOk).includes(perchToken), false);
    assert.equal(oauth.detectOAuth('acp:perch', { home, env, platform: 'darwin' }).status, 'unknown');

    for (const bad of [{}, { accessToken: '' }, { accessToken: '   ' }, { accessToken: 42 }, [], 'text']) {
      writeJson(perchFile, bad);
      assert.equal(oauth.detectOAuth('acp:perch', { home, env }).status, 'missing', JSON.stringify(bad));
      assert.equal(oauth.detectCliConfig('acp:perch', { home, env }), false);
    }
    writeFileSync(perchFile, '{not json');
    assert.equal(oauth.detectOAuth('acp:perch', { home, env }).status, 'missing');
    writeFileSync(perchFile, JSON.stringify({ accessToken: 'x'.repeat(64 * 1024 + 1) }));
    assert.equal(oauth.detectOAuth('acp:perch', { home, env }).status, 'missing');

    // PERCH_CLI_AUTH_DIR (including ~) relocates the directory.
    const customPerch = join(root, 'perch-custom');
    writeJson(join(customPerch, 'cli-auth-session.json'), { accessToken: perchToken });
    assert.equal(oauth.detectOAuth('acp:perch', { home, env: { ...env, PERCH_CLI_AUTH_DIR: customPerch } }).status, 'ok');
    assert.equal(oauth.detectOAuth('acp:perch', {
      home, env: { ...env, PERCH_CLI_AUTH_DIR: customPerch }, platform: 'darwin',
    }).status, 'ok', 'an explicit auth dir still applies on macOS');
    rmSync(customPerch, { recursive: true, force: true });
    mkdirSync(join(home, 'rel-perch'), { recursive: true });
    writeJson(join(home, 'rel-perch', 'cli-auth-session.json'), { accessToken: perchToken });
    assert.equal(oauth.detectOAuth('acp:perch', { home, env: { ...env, PERCH_CLI_AUTH_DIR: '~/rel-perch' } }).status, 'ok');
    // A bad override never falls back to a different home's credentials.
    assert.equal(oauth.detectOAuth('acp:perch', { home, env: { ...env, PERCH_CLI_AUTH_DIR: join(root, 'absent') } }).status, 'missing');

    assert.deepEqual(oauth.detectOAuth('acp:devin', { home, env }), { status: 'missing' });
    assert.equal(oauth.detectCliConfig('acp:devin', { home, env }), false);
    const devinFile = join(home, '.local', 'share', 'devin', 'credentials.toml');
    const devinKey = 'synthetic-windsurf-key-secret-456';
    mkdirSync(dirname(devinFile), { recursive: true });
    writeFileSync(devinFile, `api_server_url = "https://example.invalid"\nwindsurf_api_key = "${devinKey}"\n`);
    assert.deepEqual(oauth.detectOAuth('acp:devin', { home, env }), { status: 'ok', detail: 'credentials-file' });
    assert.equal(oauth.detectCliConfig('acp:devin', { home, env }), true);
    assert.equal(JSON.stringify(oauth.detectOAuth('acp:devin', { home, env })).includes(devinKey), false);

    for (const bad of [
      '',
      'windsurf_api_key = ""\n',
      'windsurf_api_key = "   "\n',
      "# windsurf_api_key = 'commented-out-secret'\n",
      'other_windsurf_api_key = "wrong-name"\n',
      'windsurf_api_key =\n',
      `{"windsurf_api_key":"${devinKey}"}`,
    ]) {
      writeFileSync(devinFile, bad);
      assert.equal(oauth.detectOAuth('acp:devin', { home, env }).status, 'missing', bad);
      assert.equal(oauth.detectCliConfig('acp:devin', { home, env }), false);
    }
    // Single-quoted TOML strings work; oversized files are refused before parse.
    writeFileSync(devinFile, `windsurf_api_key = '${devinKey}'\n`);
    assert.equal(oauth.detectOAuth('acp:devin', { home, env }).status, 'ok');
    writeFileSync(devinFile, `# ${'x'.repeat(64 * 1024)}\nwindsurf_api_key = "${devinKey}"\n`);
    assert.equal(oauth.detectOAuth('acp:devin', { home, env }).status, 'missing');

    // XDG_DATA_HOME relocates credentials.toml.
    const xdg = join(root, 'xdg-data');
    mkdirSync(dirname(join(xdg, 'devin', 'credentials.toml')), { recursive: true });
    writeFileSync(join(xdg, 'devin', 'credentials.toml'), `windsurf_api_key = "${devinKey}"\n`);
    assert.equal(oauth.detectOAuth('acp:devin', { home, env: { ...env, XDG_DATA_HOME: xdg } }).status, 'ok');
    assert.equal(oauth.detectOAuth('acp:devin', { home, env: { ...env, XDG_DATA_HOME: join(root, 'xdg-empty') } }).status, 'missing');

    const appData = join(root, 'appdata');
    mkdirSync(join(appData, 'devin'), { recursive: true });
    writeFileSync(join(appData, 'devin', 'credentials.toml'), `windsurf_api_key = "${devinKey}"\n`);
    assert.equal(oauth.detectOAuth('acp:devin', {
      home, env: { ...env, APPDATA: appData }, platform: 'win32',
    }).status, 'ok', 'Windows Devin credentials live under APPDATA');

    // WINDSURF_API_KEY configures the CLI but never counts as account OAuth.
    rmSync(devinFile, { force: true });
    const envKey = { ...env, WINDSURF_API_KEY: 'synthetic-env-windsurf-secret' };
    const devinEnvOauth = oauth.detectOAuth('acp:devin', { home, env: envKey });
    assert.equal(devinEnvOauth.status, 'missing');
    assert.equal(JSON.stringify(devinEnvOauth).includes('synthetic-env-windsurf-secret'), false);
    assert.equal(oauth.detectCliConfig('acp:devin', { home, env: envKey }), true);

    // Without the Hub's installed-only whoami probe, Kiro stays unknown even
    // when another CLI's credential files exist.
    writeJson(perchFile, { accessToken: perchToken });
    assert.deepEqual(oauth.detectOAuth('acp:kiro', { home, env }), { status: 'unknown' });
    assert.equal(oauth.detectCliConfig('acp:kiro', { home, env }), false);
  });

  test(`${name}: OpenCode API keys stay config while OAuth and SQLite credentials are recognized`, async t => {
    const { root, home } = makeHome(t);
    const xdg = join(root, 'xdg');
    const env = { HOME: home, USERPROFILE: home, XDG_DATA_HOME: xdg };
    const dir = join(xdg, 'opencode');
    const authFile = join(dir, 'auth.json');
    const secret = 'synthetic-opencode-key';

    assert.deepEqual(oauth.detectOAuth('acp:opencode', { home, env }), { status: 'missing' });
    assert.equal(oauth.detectCliConfig('acp:opencode', { home, env }), false);

    writeJson(authFile, { openai: { type: 'api', key: secret } });
    assert.deepEqual(oauth.detectOAuth('acp:opencode', { home, env }), { status: 'missing', detail: 'api-key' });
    assert.equal(oauth.detectCliConfig('acp:opencode', { home, env }), true);
    assert.equal(JSON.stringify(oauth.detectOAuth('acp:opencode', { home, env })).includes(secret), false);

    writeJson(authFile, { openai: { type: 'oauth', refresh: 'synthetic-opencode-refresh' } });
    assert.equal(oauth.detectOAuth('acp:opencode', { home, env }).status, 'ok');
    rmSync(authFile, { force: true });

    let sqlite;
    try { sqlite = await import('node:sqlite'); }
    catch {
      t.diagnostic('node:sqlite unavailable; legacy auth.json assertions passed, SQLite assertions skipped');
      return;
    }
    const dbFile = join(dir, 'opencode.db');
    let db = new sqlite.DatabaseSync(dbFile);
    try {
      db.exec('CREATE TABLE credential (id TEXT PRIMARY KEY, value TEXT NOT NULL)');
      db.prepare('INSERT INTO credential (id, value) VALUES (?, ?)')
        .run('synthetic-key', JSON.stringify({ type: 'key', key: secret }));
    } finally { db.close(); }
    assert.deepEqual(oauth.detectOAuth('acp:opencode', { home, env }), { status: 'missing', detail: 'api-key' });
    assert.equal(oauth.detectCliConfig('acp:opencode', { home, env }), true);

    db = new sqlite.DatabaseSync(dbFile);
    try {
      db.prepare('UPDATE credential SET value = ? WHERE id = ?')
        .run(JSON.stringify({ type: 'oauth', refresh: 'synthetic', access: 'synthetic' }), 'synthetic-key');
    } finally { db.close(); }
    assert.deepEqual(oauth.detectOAuth('acp:opencode', { home, env }), { status: 'ok', detail: 'sqlite' });
    assert.equal(JSON.stringify(oauth.detectOAuth('acp:opencode', { home, env })).includes(secret), false);
  });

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

function installKiroStatusCli(root) {
  const bin = join(root, 'bin');
  const stateFile = join(root, 'kiro-state');
  const logFile = join(root, 'kiro-calls.jsonl');
  mkdirSync(bin, { recursive: true });
  const file = join(bin, 'kiro-cli');
  writeFileSync(file, `#!${process.execPath}
const { appendFileSync, existsSync, readFileSync } = require('node:fs');
const argv = process.argv.slice(2);
const mode = existsSync(${JSON.stringify(stateFile)}) ? readFileSync(${JSON.stringify(stateFile)}, 'utf8').trim() : 'signed-in';
appendFileSync(${JSON.stringify(logFile)}, JSON.stringify({
  argv, cwd: process.cwd(), kiroHome: process.env.KIRO_HOME,
  httpProxy: process.env.HTTP_PROXY, httpsProxy: process.env.HTTPS_PROXY,
  allProxy: process.env.ALL_PROXY, noProxy: process.env.NO_PROXY,
}) + '\\n');
if (mode === 'timeout') { setInterval(() => {}, 1000); }
else if (mode === 'overflow') { process.stdout.write('x'.repeat(20 * 1024)); }
else if (argv[0] !== 'whoami') { process.exit(64); }
else if (argv.includes('--format') && mode === 'old-format') {
  process.stderr.write("error: unexpected argument '--format' found\\n");
  process.exit(2);
} else if (argv.includes('--format') && mode === 'invalid') {
  process.stdout.write('{"unexpected":true}\\n');
  process.exit(2);
} else if (mode === 'signed-out') {
  process.stdout.write('{"account":null}\\n');
  process.exit(1);
} else if (mode === 'failed') {
  process.stdout.write('{"accountType":"BuilderId","email":"stale@example.invalid"}\\n');
  process.exitCode = 2;
} else if (mode === 'api-key') {
  process.stdout.write('Authenticated with API key\\n');
} else if (mode === 'proxy-shaped') {
  process.stdout.write('{"accountType":"BuilderId","startUrl":null,"region":"us-east-1","email":null}\\n');
} else if (mode === 'old-format') {
  process.stdout.write('Logged in with Builder ID\\nProfile: synthetic-kiro-profile\\n');
} else {
  process.stdout.write(JSON.stringify({
    accountType: 'IamIdentityCenter', email: 'synthetic-kiro-identity@example.invalid',
    startUrl: 'https://example.invalid/start', region: 'us-east-1',
  }) + '\\n\\nProfile:\\nsynthetic-kiro-profile\\narn:aws:fixture\\n');
}
`, { mode: 0o700 });
  return { file, stateFile, logFile };
}

function kiroCalls(logFile) {
  return existsSync(logFile) ? readFileSync(logFile, 'utf8').trim().split('\n').filter(Boolean).map(JSON.parse) : [];
}

for (const { name, Hub, installed, kiro } of mirrors) {
  test(`${name}: Kiro list probes only installed CLI and refreshes login changes without leaking identity`, {
    timeout: 20_000, skip: process.platform === 'win32',
  }, async t => {
    const { root, home } = makeHome(t);
    const fixture = installKiroStatusCli(root);
    const dataRoot = join(root, 'agents');
    const names = ['HOME', 'USERPROFILE', 'PATH', 'KIRO_HOME'];
    const saved = Object.fromEntries(names.map(key => [key, process.env[key]]));
    const hubs = [];
    t.after(async () => {
      for (const hub of hubs) await hub.dispose();
      for (const [key, value] of Object.entries(saved)) {
        if (value === undefined) delete process.env[key];
        else process.env[key] = value;
      }
    });
    Object.assign(process.env, {
      HOME: home, USERPROFILE: home, PATH: join(root, 'bin'), KIRO_HOME: join(root, 'kiro-home'),
    });
    let isInstalled = true;
    const kiroBackend = {
      id: 'acp:kiro', descriptor: { label: 'Kiro CLI' },
      async detect() { return { installed: isInstalled, auth: 'missing' }; },
      async open() { throw new Error('sessions are not used in this test'); },
    };
    const otherBackend = id => ({
      id, descriptor: { label: id }, async detect() { return { installed: false }; },
    });
    const module = {
      claudeBackend: otherBackend('claude'), codexBackend: otherBackend('codex'),
      ACP_PRESETS: [{ key: 'kiro', label: 'Kiro CLI', command: 'kiro-cli', args: ['acp'] }],
      createAcpBackend: spec => spec.key === 'kiro' ? kiroBackend : otherBackend(`acp:${spec.key}`),
    };
    const makeHub = () => {
      const hub = new Hub({ dataRoot, load: async () => module });
      hubs.push(hub);
      return hub;
    };
    const hub = makeHub();
    const rowOf = (rows, id = 'acp:kiro') => rows.find(row => row.id === id);
    const setMode = mode => writeFileSync(fixture.stateFile, mode);

    await hub.list({ only: ['claude'], cwd: root, locale: 'en' });
    assert.equal(kiroCalls(fixture.logFile).length, 0, 'an unselected backend is not probed');
    // No prior point-and-click selection: the first installed row is probed.
    let rows = await hub.list({ cwd: root, locale: 'en' });
    assert.equal(rowOf(rows).oauth, 'ok');
    assert.equal(rowOf(rows).auth, 'missing', 'whoami must not rewrite ACP detection auth');
    assert.equal(rowOf(rows).cliConfigured, true);
    assert.deepEqual(kiroCalls(fixture.logFile).map(call => call.argv), [['whoami', '--format', 'json']]);
    for (const call of kiroCalls(fixture.logFile)) {
      assert.equal(call.cwd, home, 'status must not depend on the selected project directory');
      assert.equal(call.kiroHome, process.env.KIRO_HOME);
      assert.equal(call.httpProxy, 'http://127.0.0.1:9');
      assert.equal(call.httpsProxy, 'http://127.0.0.1:9');
      assert.equal(call.allProxy, 'http://127.0.0.1:9');
      assert.equal(call.noProxy, '');
    }

    // Ordinary reads reuse the per-hub TTL cache.
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en' });
    assert.equal(rowOf(rows).oauth, 'ok');
    assert.equal(kiroCalls(fixture.logFile).length, 1);

    setMode('signed-out');
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true });
    assert.equal(rowOf(rows).oauth, 'missing');
    assert.equal(rowOf(rows).cliConfigured, undefined);

    setMode('invalid');
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true });
    assert.equal(rowOf(rows).oauth, 'unknown');
    assert.equal(rowOf(rows).cliConfigured, undefined);

    setMode('failed');
    assert.equal((await hub.authBackend('acp:kiro', 'status')).auth, 'unknown');

    // Old CLI: unsupported --format falls back to the official plain command.
    setMode('old-format');
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true });
    assert.equal(rowOf(rows).oauth, 'ok');
    assert.deepEqual(kiroCalls(fixture.logFile).slice(-2).map(call => call.argv),
      [['whoami', '--format', 'json'], ['whoami']]);

    setMode('api-key');
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true });
    assert.equal(rowOf(rows).oauth, 'missing', 'an API key is configuration, not account OAuth');
    assert.equal(rowOf(rows).cliConfigured, true);

    setMode('signed-in');
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true });
    assert.equal(rowOf(rows).oauth, 'ok');
    const kiroAuthView = await hub.authBackend('acp:kiro', 'status');
    assert.equal(kiroAuthView.backend, 'acp:kiro');
    assert.equal(kiroAuthView.method, 'device-code');
    assert.equal(kiroAuthView.command, 'kiro-cli login --use-device-flow --license free');
    assert.equal(kiroAuthView.login, true);
    assert.equal(kiroAuthView.auth, 'ok');
    assert.ok(Array.isArray(kiroAuthView.providers) && kiroAuthView.providers.some(p => p.id === 'device'));
    if (process.platform === 'linux') {
      assert.ok(kiroAuthView.providers.some(p => p.id === 'portal'));
    }

    // Real Kiro 3.14 under the probe proxy env redacts email/startUrl to null.
    setMode('proxy-shaped');
    rows = await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true });
    assert.equal(rowOf(rows).oauth, 'ok');

    // SocialGoogle / SocialGithub / ExternalIdP under fail-closed proxy emit provider with null email.
    assert.deepEqual(kiro.kiroOauthFromJson('{"accountType":"SocialGoogle","provider":"Google","email":null}'),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson('{"accountType":"SocialGithub","provider":"GitHub","email":null}'),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson('{"accountType":"ExternalIdP","provider":"Okta","email":""}'),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson('notice: config migrated\n{"accountType":"SocialGoogle","provider":"Google","email":null}'),
      { status: 'ok', detail: 'cli-whoami' });
    assert.deepEqual(kiro.kiroOauthFromJson('{"accountType":"SocialGoogle"}'), { status: 'unknown' });
    assert.deepEqual(kiro.kiroOauthFromJson('{"accountType":"Social"}'), { status: 'unknown' });
    assert.deepEqual(kiro.kiroOauthFromText('note\nLogged in with Google\nRegion: us-east-1\n'),
      { status: 'ok', detail: 'cli-whoami' });

    // A second Hub starts with no shared cache and observes the changed login.
    setMode('signed-out');
    const otherHub = makeHub();
    const before = kiroCalls(fixture.logFile).length;
    assert.equal(rowOf(await otherHub.list({ only: ['acp:kiro'], cwd: root, locale: 'en' })).oauth, 'missing');
    assert.equal(kiroCalls(fixture.logFile).length, before + 1);
    assert.equal(rowOf(await hub.list({ only: ['acp:kiro'], cwd: root, locale: 'en' })).oauth, 'ok');

    // Uninstalled or unresolvable Kiro never launches whoami and never keeps a stale ok.
    const beforeMissing = kiroCalls(fixture.logFile).length;
    isInstalled = false;
    assert.equal(rowOf(await otherHub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true })).oauth, 'unknown');
    assert.equal(kiroCalls(fixture.logFile).length, beforeMissing);
    isInstalled = true;
    unlinkSync(fixture.file);
    assert.equal(rowOf(await otherHub.list({ only: ['acp:kiro'], cwd: root, locale: 'en', refresh: true })).oauth, 'unknown');
    assert.equal(kiroCalls(fixture.logFile).length, beforeMissing);

    const visible = JSON.stringify(rows) + JSON.stringify(await hub.authBackend('acp:kiro', 'status'));
    assert.equal(visible.includes('synthetic-kiro-identity'), false);
    assert.equal(visible.includes('synthetic-kiro-profile'), false);
    assert.equal(visible.includes('arn:aws:fixture'), false);
  });

  test(`${name}: Kiro probe bounds timeout, output and abort without exposing failures`, async t => {
    const { root, home } = makeHome(t);
    const fixture = installKiroStatusCli(root);
    const env = { HOME: home, USERPROFILE: home, PATH: join(root, 'bin') };
    writeFileSync(fixture.stateFile, 'timeout');
    const started = Date.now();
    assert.deepEqual(await kiro.probeKiroOauth(fixture.file, { env, timeoutMs: 100 }), { status: 'unknown' });
    assert.ok(Date.now() - started < 2000, 'timed-out whoami must be stopped promptly');
    writeFileSync(fixture.stateFile, 'overflow');
    assert.deepEqual(await kiro.probeKiroOauth(fixture.file, { env, timeoutMs: 1000 }), { status: 'unknown' });
    writeFileSync(fixture.stateFile, 'timeout');
    const controller = new AbortController();
    const pending = kiro.probeKiroOauth(fixture.file, { env, timeoutMs: 5000, signal: controller.signal });
    setTimeout(() => controller.abort(), 25).unref?.();
    assert.deepEqual(await pending, { status: 'unknown' });
  });

  test(`${name}: one terminal ACP executable is enough to enable DSH peers before opening the hub`, t => {
    const { root, home } = makeHome(t);
    const original = process.env.PATH;
    const savedHome = process.env.HOME, savedProfile = process.env.USERPROFILE;
    const savedPi = process.env.PI_ACP_PI_COMMAND;
    t.after(() => {
      process.env.PATH = original;
      if (savedHome === undefined) delete process.env.HOME; else process.env.HOME = savedHome;
      if (savedProfile === undefined) delete process.env.USERPROFILE; else process.env.USERPROFILE = savedProfile;
      if (savedPi === undefined) delete process.env.PI_ACP_PI_COMMAND; else process.env.PI_ACP_PI_COMMAND = savedPi;
    });
    // Isolate HOME: hostCommand also checks ~/.local/bin.
    process.env.HOME = home;
    process.env.USERPROFILE = home;
    delete process.env.PI_ACP_PI_COMMAND;
    for (const command of ['kiro-cli', 'perch', 'devin', 'qwen', 'opencode']) {
      const bin = join(root, command);
      process.env.PATH = bin;
      assert.equal(installed(root), false);
      makeExecutable(bin, process.platform === 'win32' ? `${command}.exe` : command);
      assert.equal(installed(root), true, command);
      // ~/.local/bin is also found when PATH alone lacks the command.
      rmSync(join(bin, process.platform === 'win32' ? `${command}.exe` : command), { force: true });
      assert.equal(installed(root), false);
      makeExecutable(join(home, '.local', 'bin'), process.platform === 'win32' ? `${command}.exe` : command);
      assert.equal(installed(root), true, `${command} in ~/.local/bin`);
      rmSync(join(home, '.local', 'bin'), { recursive: true, force: true });
    }
    const piOverride = makeExecutable(root, process.platform === 'win32' ? 'pi-override.exe' : 'pi-override');
    process.env.PI_ACP_PI_COMMAND = piOverride;
    const piBin = join(root, 'pi-acp');
    process.env.PATH = piBin;
    assert.equal(installed(root), false, 'pi override alone lacks pi-acp');
    const piCommand = makeExecutable(piBin, process.platform === 'win32' ? 'pi-acp.exe' : 'pi-acp');
    assert.equal(installed(root), true, 'pi-acp plus PI_ACP_PI_COMMAND is installed');
    rmSync(piCommand, { force: true });
    assert.equal(installed(root), false);
  });

  test(`${name}: list exposes cliConfigured without faking OAuth/auth and checks new ACP installs`, async t => {
    const { root, home } = makeHome(t);
    const bin = join(root, 'bin');
    const agentDir = join(home, '.pi', 'agent');
    const qwenDir = join(home, '.qwen');
    const dataRoot = join(root, 'agents');
    const names = ['HOME', 'USERPROFILE', 'PI_CODING_AGENT_DIR', 'PI_ACP_PI_COMMAND', 'QWEN_HOME', 'DSH_HOME', 'PATH',
      'CLAUDE_CONFIG_DIR', 'CODEX_HOME', 'XDG_DATA_HOME', 'OPENCODE_DB', 'WINDSURF_API_KEY', 'PERCH_CLI_AUTH_DIR'];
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
      PI_ACP_PI_COMMAND: '',
      QWEN_HOME: qwenDir,
      DSH_HOME: join(root, 'dsh'),
      PATH: bin,
      CLAUDE_CONFIG_DIR: join(root, 'claude'),
      CODEX_HOME: join(root, 'codex'),
      XDG_DATA_HOME: join(root, 'xdg'),
      OPENCODE_DB: '',
      WINDSURF_API_KEY: '',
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
        { key: 'qwen', label: 'Qwen Code', command: 'qwen', args: ['--acp'], hint: 'Install Qwen Code.' },
        { key: 'opencode', label: 'OpenCode', command: 'opencode', args: ['acp'], hint: 'Install OpenCode.' },
        { key: 'devin', label: 'Devin', command: 'devin', args: ['acp'], hint: 'Install Devin.' },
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
    writeJson(join(root, 'xdg', 'opencode', 'auth.json'), { openai: { type: 'api', key: 'synthetic-opencode-key' } });

    let rows = await hub.list({ refresh: true });
    const qwen = rowOf(rows, 'acp:qwen');
    const pi = rowOf(rows, 'acp:pi');
    assert.equal(qwen.oauth, 'missing');
    assert.equal(qwen.auth, 'missing', 'API config must not become official auth');
    assert.equal(qwen.cliConfigured, true);
    assert.equal(pi.oauth, 'missing');
    assert.equal(pi.auth, 'missing', 'API key must not become official Pi account auth');
    assert.equal(pi.cliConfigured, true);
    assert.equal(rowOf(rows, 'acp:opencode').oauth, 'missing');
    assert.equal(rowOf(rows, 'acp:opencode').cliConfigured, true);
    assert.equal(rowOf(rows, 'acp:devin').oauth, 'missing');
    assert.equal(rowOf(rows, 'acp:devin').cliConfigured, undefined);
    process.env.WINDSURF_API_KEY = 'synthetic-devin-hub-env-key';
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:devin').oauth, 'missing');
    assert.equal(rowOf(rows, 'acp:devin').cliConfigured, true);
    assert.equal(JSON.stringify(rows).includes('synthetic-devin-hub-env-key'), false);
    process.env.WINDSURF_API_KEY = '';
    assert.equal(qwen.installed, false, 'missing qwen binary is not installed');
    assert.equal(pi.installed, false, 'missing pi/pi-acp binaries are not installed');
    const listedText = JSON.stringify(rows);
    for (const secret of ['synthetic-qwen-token-plan-key', 'synthetic-pi-api-key', 'synthetic-opencode-key', root, home]) {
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

    rmSync(join(bin, 'pi'), { force: true });
    process.env.PI_ACP_PI_COMMAND = makeExecutable(join(root, 'custom-pi'), 'pi');
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:pi').installed, true, 'pi-acp honors PI_ACP_PI_COMMAND outside PATH');
    process.env.PI_ACP_PI_COMMAND = join(root, 'missing-pi');
    rows = await hub.list({ refresh: true });
    assert.equal(rowOf(rows, 'acp:pi').installed, false, 'a broken override never falls back to another pi');
    delete process.env.PI_ACP_PI_COMMAND;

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
