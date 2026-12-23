// Replay both production AgentHub loaders against local ACP executables only.
// No load injection, user CLIs, inherited credentials, or network connections.
//   node --test runtime/tests/pocket-builtin-acp.test.mjs
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, unlinkSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { fileURLToPath } from 'node:url';
import { promisify } from 'node:util';

const engines = [
  { key: 'kiro', label: 'Kiro CLI', command: 'kiro-cli' },
  { key: 'perch', label: 'Perch', command: 'perch' },
  { key: 'devin', label: 'Devin', command: 'devin' },
];
const builtinIds = engines.map(({ key }) => `acp:${key}`);
const sources = {
  host: '../agent-host/lib/agents/hub.js',
  bridge: '../bridge/dsh-go-bridge/lib/agents/hub.js',
};
const runFile = promisify(execFile);
const worker = process.argv[2] === '--builtin-acp-replay';

// The worker starts with an allowlisted environment before importing production
// modules: even module-level homedir/config lookups resolve inside the fixture.
if (worker) {
  await replay(process.argv[3], process.argv[4], process.argv[5]);
} else {
  for (const source of Object.keys(sources)) {
    for (const scenario of ['discovery', ...engines.map(({ key }) => `session:${key}`), 'custom', 'hive']) {
      test(`${source}: built-in ACP ${scenario}`, { timeout: 20_000, skip: process.platform === 'win32' }, async t => {
        const fixtureRoot = mkdtempSync(join(tmpdir(), 'pocket-builtin-acp-'));
        t.after(() => rmSync(fixtureRoot, { recursive: true, force: true }));
        const fixtureHome = join(fixtureRoot, 'home');
        const bin = join(fixtureRoot, 'bin');
        mkdirSync(fixtureHome);
        mkdirSync(bin);
        const env = {
          PATH: bin,
          HOME: fixtureHome,
          USERPROFILE: fixtureHome,
          XDG_CONFIG_HOME: join(fixtureHome, '.config'),
          XDG_DATA_HOME: join(fixtureHome, '.local', 'share'),
          XDG_CACHE_HOME: join(fixtureHome, '.cache'),
          TMPDIR: fixtureRoot,
          LANG: 'C',
        };
        try {
          await runFile(process.execPath, [fileURLToPath(import.meta.url), '--builtin-acp-replay', source, scenario, fixtureRoot], {
            cwd: fixtureRoot,
            env,
            timeout: 15_000,
            killSignal: 'SIGKILL',
            maxBuffer: 128 * 1024,
          });
        } catch (error) {
          assert.fail(`${source}/${scenario}: ${error.stderr || error.message}`);
        }
      });
    }
  }
}

async function replay(source, scenario, fixtureRoot) {
  assert.ok(Object.hasOwn(sources, source));
  assert.equal(process.env.PATH, join(fixtureRoot, 'bin'));
  // Fail at the attempted operation if production code tries to reach a socket.
  const net = await import('node:net');
  const noNetwork = () => { throw new Error('ACP replay must not open a network socket'); };
  net.Socket.prototype.connect = noNetwork;
  net.Server.prototype.listen = noNetwork;
  globalThis.fetch = noNetwork;

  const bin = join(fixtureRoot, 'bin');
  const dataRoot = join(fixtureRoot, 'data');
  const logFile = join(fixtureRoot, 'cli.jsonl');
  mkdirSync(dataRoot);
  const log = () => existsSync(logFile) ? readFileSync(logFile, 'utf8').trim().split('\n').filter(Boolean).map(JSON.parse) : [];
  const install = command => writeFileSync(join(bin, command), fakeCli(logFile), { mode: 0o700 });
  if (scenario === 'custom') {
    // Persist the format existing custom presets already use, before loading
    // either real Hub. Equal display names must not replace built-in ids.
    writeFileSync(join(dataRoot, 'custom-acp.json'), JSON.stringify(engines.map(engine => ({
      key: `custom-legacy-${engine.key}`,
      label: engine.label,
      command: `legacy-${engine.command}`,
      args: ['acp', 'literal spaces & $text; (no shell)'],
    }))));
    for (const engine of engines) install(`legacy-${engine.command}`);
  }
  for (const engine of engines) install(engine.command);
  const { AgentHub } = await import(new URL(sources[source], import.meta.url));
  const hub = new AgentHub({ dataRoot, maxLive: 8, ...(scenario === 'hive' ? { peers: [] } : {}) });
  const rows = () => hub.list({ only: builtinIds, cwd: fixtureRoot, locale: 'en', refresh: true });
  const requireBuiltins = items => {
    for (const engine of engines) {
      const matching = items.filter(row => row.id === `acp:${engine.key}`);
      assert.equal(matching.length, 1, `${source}: default AgentHub must register acp:${engine.key} exactly once`);
      assert.equal(matching[0].label, engine.label);
      assert.equal(matching[0].kind, 'acp');
      assert.equal(matching[0].custom, undefined);
    }
  };
  try {
    const discovered = await rows();
    requireBuiltins(discovered);
    if (scenario === 'discovery') {
      for (const engine of engines) {
        const row = discovered.find(row => row.id === `acp:${engine.key}`);
        assert.equal(row.installed, true);
        assert.equal(row.version, '7.8.9');
        assert.equal(row.resumable, true);
        assert.deepEqual(log().filter(entry => entry.command === engine.command).map(entry => entry.argv), [['--version']]);
      }
      assert.equal(log().some(entry => entry.method), false, 'discovery must not start an ACP session');
      // Refresh the same Hub after all executables disappear, so a stale
      // positive detection or fallback to another engine cannot pass.
      for (const engine of engines) unlinkSync(join(bin, engine.command));
      const missing = await rows();
      requireBuiltins(missing);
      for (const engine of engines) {
        const row = missing.find(row => row.id === `acp:${engine.key}`);
        assert.equal(row.installed, false);
        assert.equal(row.version, undefined);
        assert.equal(row.resumable, false);
        assert.ok(row.hint?.trim(), `${row.id} must explain the missing command`);
      }
      const before = log();
      for (const engine of engines) {
        await assert.rejects(hub.start({ backendId: `acp:${engine.key}`, target: { kind: 'create', cwd: fixtureRoot } }));
      }
      assert.deepEqual(log(), before, 'a missing CLI cannot launch a different command');
      assert.deepEqual(hub.liveSessions(), []);
    } else if (scenario.startsWith('session:')) {
      const engine = engines.find(({ key }) => key === scenario.slice('session:'.length));
      assert.ok(engine);
      const backendId = `acp:${engine.key}`;
      const key = await hub.start({ backendId, target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
      assert.equal(key, `${backendId}/local-session`);
      const started = log().filter(entry => entry.command === engine.command && entry.argv);
      assert.deepEqual(started.map(entry => entry.argv), [['--version'], ['acp']]);
      const opening = log().filter(entry => entry.command === engine.command && entry.method);
      assert.deepEqual(opening.map(entry => entry.method), ['initialize', 'session/new']);
      assert.equal(opening[0].params.protocolVersion, 1);
      assert.equal(opening[1].params.cwd, fixtureRoot);
      assert.deepEqual(opening[1].params.mcpServers, []);
      assert.ok(started.every(entry => entry.cwd === fixtureRoot));
      const initial = await hub.capabilities(key);
      assert.equal(initial.permissions, true);
      assert.equal(initial.models.current, `${engine.command}/one`);
      assert.deepEqual(initial.models.options.map(option => option.id), [`${engine.command}/one`, `${engine.command}/two`]);
      assert.equal(initial.modes.current, 'ask');
      assert.ok(initial.modes.options.some(option => option.id === 'edit'));
      assert.equal((await hub.setModel(key, `${engine.command}/two`)).kind, 'switched');
      assert.equal((await hub.setMode(key, 'edit')).mode, 'edit');
      const changed = await hub.capabilities(key);
      assert.equal(changed.models.current, `${engine.command}/two`);
      assert.equal(changed.modes.current, 'edit');
      const messages = log().filter(entry => entry.command === engine.command && entry.method);
      assert.deepEqual(messages.slice(2).map(entry => [entry.method, entry.params]), [
        ['session/set_model', { sessionId: 'local-session', modelId: `${engine.command}/two` }],
        ['session/set_mode', { sessionId: 'local-session', modeId: 'edit' }],
      ]);
      const snapshot = hub.attach(key, () => {});
      assert.ok(snapshot.events.some(event => event.type === 'model.changed' && event.model === `${engine.command}/two`));
      assert.ok(snapshot.events.some(event => event.type === 'mode.changed' && event.modeId === 'edit'));
      snapshot.detach();
      // Wait for actual streamed output before stopping. A cancelled turn must
      // not poison the next message or require restarting the CLI.
      for (const text of ['stop here', '继续']) {
        const streamed = Promise.withResolvers();
        const asked = Promise.withResolvers();
        const ended = Promise.withResolvers();
        const events = [];
        const view = hub.attach(key, message => {
          if (message.op !== 'events') return;
          events.push(...message.events);
          for (const event of message.events) {
            if (event.type === 'assistant.delta') streamed.resolve(message);
            if (event.type === 'permission.request') asked.resolve(event.request);
            if (event.type === 'turn.end') ended.resolve(event.reason.kind);
          }
        });
        try {
          const input = { text, clientMessageId: `${engine.key}-${text}` };
          assert.equal((await hub.submit(key, input)).accepted, true);
          if (text === 'stop here') {
            const { instanceId, activeTurn } = await streamed.promise;
            const receipt = await hub.cancel(key, 'user', { instanceId, turnToken: activeTurn.turnToken });
            assert.equal(receipt.outcome, 'confirmed');
            assert.equal(await ended.promise, 'interrupted');
          } else {
            const request = await Promise.race([asked.promise, ended.promise]);
            assert.equal(request.callId, 'fixture-edit', 'a tool decision must be requested before completion');
            assert.deepEqual(request.options.map(o => o.kind), ['allow-once', 'reject']);
            hub.respondPermission(key, request.requestId, { kind: 'reject' });
            assert.equal(await ended.promise, 'completed');
            assert.ok(events.some(e => e.type === 'permission.settled' && e.requestId === request.requestId && e.outcome === 'rejected'));
            const replies = events.filter(e => e.type === 'assistant.message');
            assert.deepEqual(replies.map(e => e.blocks), [[{ type: 'text', text: `${engine.command}: ${text}` }]]);
          }
        } finally {
          view.detach();
        }
      }
      const turns = log().filter(e => e.method === 'session/prompt' || e.method === 'session/cancel');
      assert.deepEqual(turns.map(e => e.method), ['session/prompt', 'session/cancel', 'session/prompt']);
      assert.ok(turns.every(e => e.command === engine.command && e.params.sessionId === 'local-session'));
    } else if (scenario === 'custom') {
      const customs = await hub.customAgents();
      assert.deepEqual(customs.map(row => [row.id, row.label]), engines.map(engine => [`acp:custom-legacy-${engine.key}`, engine.label]));
      for (const engine of engines) {
        const builtinId = `acp:${engine.key}`;
        const customId = `acp:custom-legacy-${engine.key}`;
        const listed = await hub.list({ only: [builtinId, customId], cwd: fixtureRoot });
        assert.equal(listed.find(row => row.id === builtinId).custom, undefined);
        assert.equal(listed.find(row => row.id === customId).custom, true);
        const builtinKey = await hub.start({ backendId: builtinId, target: { kind: 'create', cwd: fixtureRoot } });
        const customKey = await hub.start({ backendId: customId, target: { kind: 'create', cwd: fixtureRoot } });
        assert.equal(builtinKey, `${builtinId}/local-session`);
        assert.equal(customKey, `${customId}/local-session`);
        assert.notEqual(builtinKey, customKey);
        assert.deepEqual(log().filter(entry => entry.command === `legacy-${engine.command}` && entry.argv).map(entry => entry.argv),
          [['acp', 'literal spaces & $text; (no shell)']]);
        assert.equal((await hub.capabilities(builtinKey)).models.current, `${engine.command}/one`);
        assert.equal((await hub.capabilities(customKey)).models.current, `legacy-${engine.command}/one`);
        await assert.rejects(hub.removeCustomAgent(builtinId), { code: 'unknown-custom-agent' });
        await hub.removeCustomAgent(customId);
        assert.equal(hub.attach(customKey, () => {}).key, customKey, 'removing custom config preserves its live session');
        await hub.close(customKey);
        await assert.rejects(hub.start({ backendId: customId, target: { kind: 'create', cwd: fixtureRoot } }), { code: 'unknown-backend' });
        await hub.close(builtinKey);
        const again = await hub.start({ backendId: builtinId, target: { kind: 'create', cwd: fixtureRoot } });
        assert.equal(again, builtinKey, 'removing a same-label custom entry cannot unregister the built-in');
        await hub.close(again);
      }
      assert.deepEqual(await hub.customAgents(), []);
      requireBuiltins(await rows());
    } else if (scenario === 'hive') {
      // Enumeration exercises the Hub's real local peer driver without
      // opening a room/session (which would lend a loopback MCP server).
      await hub.rooms.ready;
      const available = async () => (await hub.peers.around()).agents;
      const visible = await available();
      for (const engine of engines) {
        assert.deepEqual(visible.find(row => row.id === `acp:${engine.key}`), { id: `acp:${engine.key}`, label: engine.label });
      }
      await hub.keepHiveAvailability({ backend: 'acp:perch', disabled: true });
      assert.equal((await available()).some(row => row.id === 'acp:perch'), false);
      assert.equal((await hub.list({ only: [], cwd: fixtureRoot })).find(row => row.id === 'acp:perch').installed, true,
        'Hive policy must not hide the engine from manual chat');
      await hub.keepHiveAvailability({ backend: 'acp:perch', disabled: false });
      assert.equal((await available()).some(row => row.id === 'acp:perch'), true);
      unlinkSync(join(bin, 'devin'));
      await rows();
      assert.equal((await available()).some(row => row.id === 'acp:devin'), false);
      assert.ok((await available()).some(row => row.id === 'acp:kiro'));
      assert.equal(log().some(entry => entry.method), false, 'Hive discovery must not start a session');
    } else {
      assert.fail(`unknown replay scenario: ${scenario}`);
    }
  } finally {
    await hub.dispose();
  }
}

function fakeCli(logFile) {
  return `#!${process.execPath}
const { appendFileSync } = require('node:fs');
const { basename } = require('node:path');
const { createInterface } = require('node:readline');
const command = basename(process.argv[1]);
const argv = process.argv.slice(2);
const record = value => appendFileSync(${JSON.stringify(logFile)}, JSON.stringify({ command, ...value }) + '\\n');
record({ argv, cwd: process.cwd() });
if (argv.length === 1 && argv[0] === '--version') {
  console.log(command + ' 7.8.9');
  process.exit(0);
}
if (argv[0] !== 'acp' || (!command.startsWith('legacy-') && argv.length !== 1)) process.exit(64);
const send = (id, result) => console.log(JSON.stringify({ jsonrpc: '2.0', id, result }));
const chunk = text => console.log(JSON.stringify({ jsonrpc: '2.0', method: 'session/update', params: {
  sessionId: 'local-session', update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text } },
} }));
let pending, reply;
createInterface({ input: process.stdin }).on('line', line => {
  const { id, method, params, result } = JSON.parse(line);
  if (id === 'approval' && !method) {
    if (result?.outcome?.outcome !== 'selected' || result.outcome.optionId !== 'deny-once') process.exit(65);
    chunk(reply);
    return send(pending, { stopReason: 'end_turn' });
  }
  record({ method, params });
  if (method === 'initialize') return send(id, { protocolVersion: 1, agentCapabilities: {} });
  if (method === 'session/new') return send(id, {
    sessionId: 'local-session',
    models: {
      currentModelId: command + '/one',
      availableModels: ['one', 'two'].map(model => ({ modelId: command + '/' + model, name: model })),
    },
    modes: {
      currentModeId: 'ask',
      availableModes: [{ id: 'ask', name: 'Ask' }, { id: 'edit', name: 'Edit' }],
    },
  });
  if (method === 'session/set_model' || method === 'session/set_mode') return send(id, {});
  if (method === 'session/prompt') {
    pending = id;
    reply = params.prompt[0].text;
    chunk(command + ': ');
    if (reply === 'stop here') return;
    return console.log(JSON.stringify({ jsonrpc: '2.0', id: 'approval', method: 'session/request_permission', params: {
      sessionId: 'local-session', toolCall: { toolCallId: 'fixture-edit', title: 'Fixture edit' },
      options: [{ optionId: 'yes-once', kind: 'allow_once', name: 'Allow' },
                { optionId: 'deny-once', kind: 'reject_once', name: 'Reject' }],
    } }));
  }
  if (method === 'session/cancel') return send(pending, { stopReason: 'cancelled' });
  if (id !== undefined) console.log(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32601, message: method } }));
});
`;
}
