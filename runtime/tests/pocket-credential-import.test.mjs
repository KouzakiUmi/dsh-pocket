// Synthetic Android DSH credential-import fixtures only. No real home,
// credential file, key, runtime, network or host channel is touched.
import assert from 'node:assert/strict';
import { existsSync, mkdirSync, mkdtempSync, readdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';

const mirrors = [
  {
    name: 'agent-host',
    vendor: await import('../agent-host/lib/vendor/agent-backends/agent-backends.mjs'),
    Hub: (await import('../agent-host/lib/agents/hub.js')).AgentHub,
    commands: await import('../agent-host/lib/agents/commands.js'),
    credentialImport: await import('../agent-host/lib/agents/credential-import.js'),
  },
  {
    name: 'bridge',
    vendor: await import('../bridge/dsh-go-bridge/lib/vendor/agent-backends/agent-backends.mjs'),
    Hub: (await import('../bridge/dsh-go-bridge/lib/agents/hub.js')).AgentHub,
    commands: await import('../bridge/dsh-go-bridge/lib/agents/commands.js'),
    credentialImport: await import('../bridge/dsh-go-bridge/lib/agents/credential-import.js'),
  },
];

const TICKET_A = '0123456789abcdef0123456789abcdef';
const TICKET_B = 'fedcba9876543210fedcba9876543210';
const IMPORTED_KEY = 'synthetic-import-key-12345';

function request(overrides = {}) {
  return {
    name: 'Imported Relay',
    endpoints: { openai: 'https://relay.example.com/v1' },
    models: ['model-a'],
    ...overrides,
  };
}

function payload(overrides = {}) {
  return {
    ref: 'DEEPSEEK_API_KEY',
    name: 'Imported Relay',
    endpoints: { openai: 'https://relay.example.com/v1' },
    createdAt: Date.now(),
    ...overrides,
  };
}

async function fixture(t, mirror, { noRuntimeRoot = false, dataRootRelative, withoutDshHome = false } = {}) {
  const root = mkdtempSync(join(tmpdir(), 'pocket-import-proof-'));
  const home = join(root, 'home');
  const dshHome = join(home, '.dsh');
  const dataRoot = join(root, dataRootRelative ?? 'home/.dsh/dsh-go/agents');
  const piDir = join(root, 'pi');
  mkdirSync(home, { recursive: true });
  mkdirSync(dshHome, { recursive: true });
  mkdirSync(dataRoot, { recursive: true });
  mkdirSync(piDir, { recursive: true });
  const names = [
    'HOME', 'USERPROFILE', 'DSH_HOME', 'DSH_GO_RUNTIME_ROOT', 'DSH_GO_OHOS_NATIVE_LIBRARY_DIR',
    'PI_CODING_AGENT_DIR', 'XDG_DATA_HOME', 'CLAUDE_CONFIG_DIR', 'CODEX_HOME', 'LOCALAPPDATA',
  ];
  const saved = Object.fromEntries(names.map(key => [key, process.env[key]]));
  Object.assign(process.env, {
    HOME: home,
    USERPROFILE: home,
    DSH_HOME: dshHome,
    DSH_GO_RUNTIME_ROOT: join(root, 'runtime-root'),
    PI_CODING_AGENT_DIR: piDir,
    XDG_DATA_HOME: join(root, 'xdg'),
    CLAUDE_CONFIG_DIR: join(root, 'claude'),
    CODEX_HOME: join(root, 'codex'),
    LOCALAPPDATA: join(root, 'localappdata'),
  });
  delete process.env.DSH_GO_OHOS_NATIVE_LIBRARY_DIR;
  if (noRuntimeRoot) delete process.env.DSH_GO_RUNTIME_ROOT;
  if (withoutDshHome) delete process.env.DSH_HOME;
  writeFileSync(join(dshHome, '.credentials.yaml'), [
    'refs:',
    `  DEEPSEEK_API_KEY: ${IMPORTED_KEY}`,
    '  OPENAI_API_KEY: synthetic-openai-key-67890',
    '  BAD_KEY: "bad key"',
    '  OAUTH_TOKEN: synthetic-oauth-token',
    '  CHANNEL_FOO_TOKEN: synthetic-channel-token',
    '',
  ].join('\n'));
  const backend = id => ({
    id,
    descriptor: { label: id },
    async detect() { return { installed: true, auth: 'missing' }; },
    async open() { throw new Error('sessions are not used in this test'); },
  });
  const module = {
    ...mirror.vendor,
    claudeBackend: backend('claude'),
    codexBackend: backend('codex'),
    ACP_PRESETS: [],
    useClaudeSdkModule() {},
  };
  const hub = new mirror.Hub({ dataRoot, load: async () => module });
  const commands = mirror.commands.createAgentCommands(hub);
  t.after(async () => {
    await hub.dispose();
    for (const [key, value] of Object.entries(saved)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
    rmSync(root, { recursive: true, force: true });
  });
  const ticketPath = ticket => join(dataRoot, `.import-${ticket}.json`);
  return {
    root, home, dshHome, dataRoot, hub,
    credentialImport: mirror.credentialImport,
    run: message => mirror.commands.runAgentCommand(commands, { id: 1, ...message }),
    ticketPath,
    writeTicket(ticket, value, raw) {
      const file = ticketPath(ticket);
      writeFileSync(file, raw === undefined ? JSON.stringify(value) : raw);
      return file;
    },
    exists: ticket => existsSync(ticketPath(ticket)),
    leftovers: () => readdirSync(dataRoot).filter(name => name.startsWith('.import-')),
    token: ref => mirror.vendor.fileChannelTokens(undefined, () => {}).read(ref),
    async channelCount() { return (await hub.channels()).channels.length; },
  };
}

function assertNoLeak(reply, fixture, secrets) {
  const text = JSON.stringify(reply);
  for (const secret of secrets) assert.equal(text.includes(secret), false, 'import reply must not echo secrets or tickets');
  for (const path of [fixture.root, fixture.dshHome, fixture.dataRoot]) {
    assert.equal(text.includes(path), false, 'import reply must not echo host paths');
  }
}

for (const mirror of mirrors) {
  test(`${mirror.name}: imports a DSH API key once into a new channel and keeps old channel-save`, async t => {
    const f = await fixture(t, mirror);
    f.writeTicket(TICKET_A, payload());
    const result = await f.run({ op: 'channel-save', ...request(), dshImport: TICKET_A });
    assert.equal(result.ok, true, JSON.stringify(result));
    assert.equal(result.result.channel.name, 'Imported Relay');
    assert.equal(result.result.channel.keyTail, '2345');
    assert.deepEqual(result.result.channel.endpoints, request().endpoints);
    assert.deepEqual(result.result.channel.models, ['model-a']);
    assert.equal(f.exists(TICKET_A), false);
    assert.deepEqual(f.leftovers(), []);
    assertNoLeak(result, f, [TICKET_A, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    assert.equal(f.token('DEEPSEEK_API_KEY'), IMPORTED_KEY, 'source DSH credential stays intact');

    const reused = await f.run({ op: 'channel-save', ...request(), dshImport: TICKET_A });
    assert.equal(reused.ok, false);
    assert.equal(reused.error.code, 'bad-request');
    assertNoLeak(reused, f, [TICKET_A, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    assert.equal(await f.channelCount(), 1);

    // Old clients send key/channelId without dshImport; that path is unchanged.
    const normal = await f.run({
      op: 'channel-save',
      name: 'Normal Relay',
      endpoints: { openai: 'https://normal.example/v1' },
      models: ['normal-model'],
      key: 'sk-synthetic-normal-key-9999',
    });
    assert.equal(normal.ok, true, JSON.stringify(normal));
    assert.equal(normal.result.channel.keyTail, '9999');

    const concurrentRequest = {
      name: 'Concurrent Relay',
      endpoints: { openai: 'https://concurrent.example/v1' },
      models: ['concurrent-model'],
    };
    f.writeTicket(TICKET_B, payload({ name: concurrentRequest.name, endpoints: concurrentRequest.endpoints }));
    const [first, second] = await Promise.all([
      f.run({ op: 'channel-save', ...concurrentRequest, dshImport: TICKET_B }),
      f.run({ op: 'channel-save', ...concurrentRequest, dshImport: TICKET_B }),
    ]);
    assert.equal([first, second].filter(reply => reply.ok).length, 1);
    assert.equal([first, second].filter(reply => !reply.ok).length, 1);
    assert.equal(f.exists(TICKET_B), false);
    assert.deepEqual(f.leftovers(), []);
    const failed = first.ok ? second : first;
    assertNoLeak(failed, f, [TICKET_B, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    assert.equal(await f.channelCount(), 3);
  });

  test(`${mirror.name}: import requires the Android runtime marker and DSH_HOME/dsh-go/agents layout`, async t => {
    const noMarker = await fixture(t, mirror, { noRuntimeRoot: true });
    noMarker.writeTicket(TICKET_A, payload());
    const denied = await noMarker.run({ op: 'channel-save', ...request(), dshImport: TICKET_A });
    assert.equal(denied.ok, false);
    assert.equal(denied.error.code, 'bad-request');
    assertNoLeak(denied, noMarker, [TICKET_A, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    assert.equal(noMarker.exists(TICKET_A), true, 'an unavailable host does not touch the ticket');
    assert.equal(await noMarker.channelCount(), 0);

    const wrongRoot = await fixture(t, mirror, { dataRootRelative: 'other/agents' });
    wrongRoot.writeTicket(TICKET_A, payload());
    const wrong = await wrongRoot.run({ op: 'channel-save', ...request(), dshImport: TICKET_A });
    assert.equal(wrong.ok, false);
    assert.equal(wrong.error.code, 'bad-request');
    assertNoLeak(wrong, wrongRoot, [TICKET_A, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    assert.equal(wrongRoot.exists(TICKET_A), true);
    assert.equal(await wrongRoot.channelCount(), 0);

    // DSH_HOME may be omitted when HOME/.dsh is the default layout.
    const defaultHome = await fixture(t, mirror, { withoutDshHome: true });
    defaultHome.writeTicket(TICKET_A, payload());
    const allowed = await defaultHome.run({ op: 'channel-save', ...request(), dshImport: TICKET_A });
    assert.equal(allowed.ok, true, JSON.stringify(allowed));
    assert.equal(defaultHome.exists(TICKET_A), false);
    assert.equal(defaultHome.credentialImport.dshImportAvailable(defaultHome.dataRoot), true);
  });

  test(`${mirror.name}: import rejects key/channelId/ref combinations and malformed tickets`, async t => {
    const f = await fixture(t, mirror);
    for (const extra of [{ key: 'sk-synthetic-conflict' }, { channelId: 'existing' }, { ref: 'DEEPSEEK_API_KEY' }]) {
      f.writeTicket(TICKET_A, payload());
      const reply = await f.run({ op: 'channel-save', ...request(), ...extra, dshImport: TICKET_A });
      assert.equal(reply.ok, false);
      assert.equal(reply.error.code, 'bad-request');
      assert.equal(f.exists(TICKET_A), true, 'rejected combinations do not consume the ticket');
      assertNoLeak(reply, f, [TICKET_A, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    }
    assert.equal(await f.channelCount(), 0);

    const refOnly = await f.run({ op: 'channel-save', ...request(), ref: 'DEEPSEEK_API_KEY' });
    assert.equal(refOnly.ok, false);
    assert.equal(refOnly.error.code, 'bad-request');
    assert.equal(await f.channelCount(), 0);

    for (const badTicket of ['abc', TICKET_A.toUpperCase(), `${TICKET_A}0`, 'g'.repeat(32), 123]) {
      const reply = await f.run({ op: 'channel-save', ...request(), dshImport: badTicket });
      assert.equal(reply.ok, false);
      assert.equal(reply.error.code, 'bad-request');
      assertNoLeak(reply, f, [TICKET_A, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    }
    assert.equal(await f.channelCount(), 0);
  });

  test(`${mirror.name}: ticket content must match name/endpoints, age and structure before using the key`, async t => {
    const f = await fixture(t, mirror);
    let sequence = 1;
    const nextTicket = () => (sequence++).toString(16).padStart(32, '0');
    const rejected = async (makeTicket, req = request()) => {
      const ticket = nextTicket();
      makeTicket(ticket);
      const reply = await f.run({ op: 'channel-save', ...req, dshImport: ticket });
      assert.equal(reply.ok, false, JSON.stringify(reply));
      assert.equal(reply.error.code, 'bad-request');
      assert.equal(f.exists(ticket), false, 'a consumed ticket is deleted');
      assert.deepEqual(f.leftovers(), []);
      assertNoLeak(reply, f, [ticket, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
      return reply;
    };

    await rejected(ticket => f.writeTicket(ticket, payload({ name: 'Another Name' })));
    await rejected(ticket => f.writeTicket(ticket, payload({ endpoints: { openai: 'https://other.example/v1' } })));
    await rejected(ticket => f.writeTicket(ticket, payload({ endpoints: { openai: 'https://relay.example.com/v1', responses: 'https://relay.example.com/v1' } })));
    await rejected(ticket => f.writeTicket(ticket, payload({ endpoints: { openai: 'https://relay.example.com/v1/' } })));
    await rejected(ticket => f.writeTicket(ticket, payload({ createdAt: Date.now() - 120_001 })));
    await rejected(ticket => f.writeTicket(ticket, payload({ createdAt: Date.now() + 1_000 })));
    await rejected(ticket => f.writeTicket(ticket, payload({ createdAt: 'now' })));
    await rejected(ticket => f.writeTicket(ticket, payload({ extra: true })));
    await rejected(ticket => f.writeTicket(ticket, { ...payload(), createdAt: undefined }));
    await rejected(ticket => f.writeTicket(ticket, null, '{not json'));
    assert.equal(await f.channelCount(), 0);

    // Equal endpoint content in another key order still matches the actual request.
    const twoProtocols = {
      name: 'Two Protocol Relay',
      endpoints: { openai: 'https://two.example/v1', responses: 'https://two.example/v1' },
      models: ['two-model'],
    };
    const orderedTicket = nextTicket();
    f.writeTicket(orderedTicket, payload({
      name: twoProtocols.name,
      endpoints: { responses: twoProtocols.endpoints.responses, openai: twoProtocols.endpoints.openai },
    }));
    const matched = await f.run({ op: 'channel-save', ...twoProtocols, dshImport: orderedTicket });
    assert.equal(matched.ok, true, JSON.stringify(matched));
    assert.equal(await f.channelCount(), 1);

    // A symlinked ticket is never followed; the outside target is untouched.
    const outside = join(f.root, 'outside-ticket.json');
    const outsideText = JSON.stringify(payload({ name: 'Symlink Relay' }));
    writeFileSync(outside, outsideText);
    const linkTicket = nextTicket();
    symlinkSync(outside, f.ticketPath(linkTicket));
    const linked = await f.run({
      op: 'channel-save',
      ...request({ name: 'Symlink Relay' }),
      dshImport: linkTicket,
    });
    assert.equal(linked.ok, false);
    assert.equal(linked.error.code, 'bad-request');
    assert.equal(readFileSync(outside, 'utf8'), outsideText);
    assert.equal(f.exists(linkTicket), false);
    assert.deepEqual(f.leftovers(), []);
    assertNoLeak(linked, f, [linkTicket, IMPORTED_KEY, 'DEEPSEEK_API_KEY']);
    assert.equal(await f.channelCount(), 1);
  });

  test(`${mirror.name}: only non-reserved DSH API-key refs with checked keys can be imported`, async t => {
    const { credentialImport } = mirror;
    for (const ref of ['DEEPSEEK_API_KEY', 'OPENAI_API_KEY', 'provider.key:v1', '_key', 'A_B-C.D:E']) {
      assert.equal(credentialImport.validDshImportRef(ref), true, ref);
    }
    for (const ref of [
      '', null, 5, '1BAD', '-BAD', 'bad key', 'bad/key', 'bad\\key', 'A'.repeat(129),
      'CHANNEL_FOO', 'channel_foo', 'OAUTH_TOKEN', 'user_password', 'SESSION_ID', 'cookie',
      'refresh_token', 'private_key', 'secret', 'SSH_KEY', 'login', 'jwt', 'ACCESS_TOKEN',
      'access-token', 'AUTHORIZATION', 'bearer-Token', 'GITHUB_API_KEY', 'WORK_TOKEN', 'DSH_GO_KEY',
    ]) {
      assert.equal(credentialImport.validDshImportRef(ref), false, String(ref));
    }

    const f = await fixture(t, mirror);
    let sequence = 0x100;
    const nextTicket = () => (sequence++).toString(16).padStart(32, '0');
    const rejected = async (ref, req = request()) => {
      const ticket = nextTicket();
      f.writeTicket(ticket, payload({ ref, name: req.name, endpoints: req.endpoints }));
      const reply = await f.run({ op: 'channel-save', ...req, dshImport: ticket });
      assert.equal(reply.ok, false, JSON.stringify(reply));
      assert.equal(f.exists(ticket), false);
      assert.deepEqual(f.leftovers(), []);
      assertNoLeak(reply, f, [ticket, ref, IMPORTED_KEY, 'bad key', 'synthetic-oauth-token', 'synthetic-channel-token']);
      return reply;
    };

    for (const ref of ['CHANNEL_FOO_TOKEN', 'OAUTH_TOKEN', '1BAD', 'bad/ref']) await rejected(ref);
    const missing = await rejected('MISSING_API_KEY');
    assert.equal(missing.error.code, 'bad-request');
    const badKey = await rejected('BAD_KEY');
    assert.equal(badKey.error.code, 'api-key-invalid');
    assert.equal(await f.channelCount(), 0);
    assert.equal(f.token('DEEPSEEK_API_KEY'), IMPORTED_KEY, 'blocked/reserved refs are never consumed');
  });
}
