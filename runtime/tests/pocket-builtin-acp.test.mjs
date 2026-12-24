// Replay both production AgentHub loaders against local ACP executables only.
// No load injection, user CLIs, inherited credentials, or network connections.
//   node --test runtime/tests/pocket-builtin-acp.test.mjs
import assert from 'node:assert/strict';
import { execFile } from 'node:child_process';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, rmSync, statSync, unlinkSync, writeFileSync } from 'node:fs';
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
// Perch 2.4 offers no ACP model selector; the host lists the CLI's tiers.
const perchTiers = [['standard', 'Standard'], ['standard_max', 'Standard 1M'], ['pro', 'Pro'], ['pro_max', 'Pro 1M']];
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
  const scenarios = [
    'discovery', ...engines.map(({ key }) => `session:${key}`),
    'home-bin', 'permissions-autoapprove', 'guards', 'custom', 'hive',
  ];
  for (const source of Object.keys(sources)) {
    for (const scenario of scenarios) {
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
  for (const source of Object.keys(sources)) {
    test(`${source}: ACP dispose kills detached process group (child and grandchild)`, {
      timeout: 15_000, skip: process.platform !== 'linux',
    }, async t => {
      await assertProcessGroupCleanup(source, t);
    });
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
  const install = (command, dir = bin) => {
    mkdirSync(dir, { recursive: true });
    writeFileSync(join(dir, command), fakeCli(logFile, scenario, fixtureRoot), { mode: 0o700 });
  };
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
  const homeBin = join(process.env.HOME, '.local', 'bin');
  for (const engine of engines) install(engine.command, scenario === 'home-bin' ? homeBin : bin);
  const { AgentHub } = await import(new URL(sources[source], import.meta.url));
  const { createAgentCommands, runAgentCommand } = await import(
    new URL(sources[source].replace('hub.js', 'commands.js'), import.meta.url));
  const hub = new AgentHub({
    dataRoot,
    maxLive: 8,
    ...(scenario === 'hive' ? { peers: [] } : {}),
    ...(scenario === 'guards' ? { mcpServers: () => [{ name: 'peers', command: process.execPath, args: ['-e', ''] }] } : {}),
  });
  const rows = () => hub.list({ only: builtinIds, cwd: fixtureRoot, locale: 'en', refresh: true });
  const discoveryArgs = engine => engine.key === 'kiro'
    ? [['--version'], ['whoami', '--format', 'json']] : [['--version']];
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
        assert.deepEqual(log().filter(entry => entry.command === engine.command).map(entry => entry.argv), discoveryArgs(engine));
        if (engine.key === 'kiro') assert.equal(row.oauth, 'ok');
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
      const perch = engine.key === 'perch';
      const perchFile = join(process.env.HOME, '.perch', 'cli-settings.json');
      const perchLoads = () => log().filter(entry => entry.loaded).map(entry => [entry.via, entry.loaded, entry.pid]);
      const perchProcesses = () => log().filter(entry => entry.command === 'perch' && entry.argv?.[0] === 'acp').length;
      let perchPid;
      if (perch) {
        // Saved by the Perch CLI (/model); keys this host does not know must survive.
        mkdirSync(join(process.env.HOME, '.perch'), { recursive: true });
        writeFileSync(perchFile, JSON.stringify({ version: 1, roostChoice: 'standard_max', persona: 'kept', theme: { name: 'dark' } }));
      }
      const key = await hub.start({ backendId, target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
      assert.equal(key, `${backendId}/local-session`);
      const started = log().filter(entry => entry.command === engine.command && entry.argv);
      assert.deepEqual(started.map(entry => entry.argv), [...discoveryArgs(engine), ['acp']]);
      const opening = log().filter(entry => entry.command === engine.command && entry.method);
      assert.deepEqual(opening.map(entry => entry.method), ['initialize', 'session/new']);
      assert.equal(opening[0].params.protocolVersion, 1);
      assert.equal(opening[1].params.cwd, fixtureRoot);
      assert.deepEqual(opening[1].params.mcpServers, []);
      assert.ok(started.every(entry => entry.cwd === (entry.argv[0] === 'whoami' ? process.env.HOME : fixtureRoot)));
      const initial = await hub.capabilities(key);
      assert.equal(initial.permissions, true);
      const nextMode = perch ? 'take_the_wheel' : 'edit';
      const nextModel = perch ? 'pro' : `${engine.command}/two`;
      if (perch) {
        // Perch's four native permission modes, with no synthetic bypassPermissions.
        assert.equal(initial.modes.current, 'default');
        assert.deepEqual(initial.modes.options.map(option => option.id),
          ['default', 'auto_review', 'take_the_wheel', 'plan']);
        assert.equal(initial.modes.options.some(option => option.id === 'bypassPermissions'), false);
        assert.equal(initial.syntheticBypass, undefined);
        // session/new carries no models: the current tier is the one Perch read.
        const firstPid = opening[0].pid;
        assert.deepEqual(perchLoads(), [['session/new', 'standard_max', firstPid]]);
        assert.equal(log().find(entry => entry.loaded).home, process.env.HOME);
        assert.equal(initial.models.current, 'standard_max');
        assert.deepEqual(initial.models.options.map(option => [option.id, option.label]), perchTiers);
        assert.equal((await hub.setMode(key, nextMode)).mode, nextMode);
        const unknown = await hub.setModel(key, 'perch/two');
        assert.equal(unknown.kind, 'refused');
        assert.equal(perchProcesses(), 1, 'an unknown model must not restart Perch');
        assert.equal((await hub.setModel(key, nextModel)).kind, 'switched');
        const changed = await hub.capabilities(key);
        assert.equal(changed.models.current, nextModel);
        assert.equal(changed.modes.current, nextMode);
        assert.deepEqual(JSON.parse(readFileSync(perchFile, 'utf8')),
          { version: 1, roostChoice: nextModel, persona: 'kept', theme: { name: 'dark' } });
        assert.equal(statSync(perchFile).mode & 0o777, 0o600);
        // The same session reloads in a new process; the old one is closed.
        const messages = log().filter(entry => entry.command === 'perch' && entry.method);
        assert.deepEqual(messages.slice(2).map(entry => entry.method),
          ['session/set_mode', 'initialize', 'session/load', 'session/set_mode']);
        const [, , firstMode, reinit, load, restored] = messages;
        assert.equal(firstMode.pid, firstPid);
        perchPid = reinit.pid;
        assert.notEqual(perchPid, firstPid);
        assert.ok(load.pid === perchPid && restored.pid === perchPid);
        assert.deepEqual(load.params, { sessionId: 'local-session', cwd: fixtureRoot, mcpServers: [] });
        assert.deepEqual(restored.params, { sessionId: 'local-session', modeId: nextMode }, 'the picked mode is reapplied');
        assert.deepEqual(perchLoads().slice(1), [['session/load', nextModel, perchPid]]);
        assert.equal(await exited(firstPid), true, 'the replaced Perch process must exit');
      } else {
        assert.equal(initial.models.current, `${engine.command}/one`);
        assert.deepEqual(initial.models.options.map(option => option.id), [`${engine.command}/one`, `${engine.command}/two`]);
        assert.equal(initial.modes.current, 'ask');
        assert.ok(initial.modes.options.some(option => option.id === 'edit'));
        assert.equal((await hub.setModel(key, nextModel)).kind, 'switched');
        assert.equal((await hub.setMode(key, nextMode)).mode, nextMode);
        const changed = await hub.capabilities(key);
        assert.equal(changed.models.current, nextModel);
        assert.equal(changed.modes.current, nextMode);
        const messages = log().filter(entry => entry.command === engine.command && entry.method);
        assert.deepEqual(messages.slice(2).map(entry => [entry.method, entry.params]), [
          ['session/set_model', { sessionId: 'local-session', modelId: nextModel }],
          ['session/set_mode', { sessionId: 'local-session', modeId: nextMode }],
        ]);
      }
      const snapshot = hub.attach(key, () => {});
      assert.ok(snapshot.events.some(event => event.type === 'model.changed' && event.model === nextModel));
      assert.ok(snapshot.events.some(event => event.type === 'mode.changed' && event.modeId === nextMode));
      // session/load replays the conversation; the reload must not repeat it.
      assert.equal(JSON.stringify(snapshot.events).includes('replayed'), false);
      if (perch) assert.equal(hub.liveSessions().find(row => row.key === key).model, nextModel);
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
            if (perch) {
              const busy = await hub.setModel(key, 'pro_max');
              assert.equal(busy.kind, 'refused', 'a running turn cannot be interrupted by a model switch');
              assert.equal(JSON.parse(readFileSync(perchFile, 'utf8')).roostChoice, nextModel);
            }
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
      if (perch) {
        assert.ok(turns.every(e => e.pid === perchPid), 'prompts go to the reloaded process');
        // Settings this host cannot read are never overwritten, and nothing restarts.
        const processes = perchProcesses();
        for (const text of ['{not json', JSON.stringify({ version: 2, roostChoice: 'pro' }), '[]']) {
          writeFileSync(perchFile, text);
          const refused = await hub.setModel(key, 'standard');
          assert.equal(refused.kind, 'refused', text);
          assert.ok(refused.reason);
          assert.equal(readFileSync(perchFile, 'utf8'), text);
          assert.equal((await hub.capabilities(key)).models.current, nextModel);
        }
        assert.equal(perchProcesses(), processes);
        // A reload that fails keeps the running process and puts the file back.
        const kept = `${JSON.stringify({ version: 1, roostChoice: nextModel, persona: 'kept' })}\n`;
        writeFileSync(perchFile, kept);
        writeFileSync(join(fixtureRoot, 'fail-load'), '1');
        assert.equal((await hub.setModel(key, 'standard')).kind, 'refused');
        unlinkSync(join(fixtureRoot, 'fail-load'));
        assert.equal(readFileSync(perchFile, 'utf8'), kept);
        assert.equal(perchProcesses(), processes + 1);
        assert.equal((await hub.capabilities(key)).models.current, nextModel);
        assert.equal(await exited(perchPid, 300), false, 'the session keeps its process after a failed reload');
        await hub.close(key);

        // PERCH_CLI_SETTINGS_DIR moves the settings; a manual /model pin is shown as current.
        const customDir = join(fixtureRoot, 'perch-settings');
        const customFile = join(customDir, 'cli-settings.json');
        mkdirSync(customDir);
        writeFileSync(customFile, JSON.stringify({ version: 1, roostChoice: 'pro', manualModelOptionId: 'claude-pinned', extra: 1 }));
        process.env.PERCH_CLI_SETTINGS_DIR = customDir;
        try {
          const pinnedKey = await hub.start({ backendId, target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
          const pinned = await hub.capabilities(pinnedKey);
          assert.equal(pinned.models.current, 'claude-pinned');
          assert.deepEqual(pinned.models.options.map(option => option.id), [...perchTiers.map(([id]) => id), 'claude-pinned']);
          const loadedPin = log().filter(entry => entry.loaded).at(-1);
          assert.deepEqual([loadedPin.via, loadedPin.loaded, loadedPin.settingsDir], ['session/new', 'claude-pinned', customDir]);
          const count = perchProcesses();
          assert.equal((await hub.setModel(pinnedKey, 'claude-pinned')).kind, 'switched');
          assert.equal(perchProcesses(), count, 'keeping the current pin does not restart Perch');
          assert.equal((await hub.setModel(pinnedKey, 'standard')).kind, 'switched');
          assert.deepEqual(JSON.parse(readFileSync(customFile, 'utf8')), { version: 1, roostChoice: 'standard', extra: 1 });
          const unpinned = await hub.capabilities(pinnedKey);
          assert.equal(unpinned.models.current, 'standard');
          assert.deepEqual(unpinned.models.options.map(option => option.id), perchTiers.map(([id]) => id));
          assert.deepEqual(perchLoads().at(-1).slice(0, 2), ['session/load', 'standard']);
          assert.equal(readFileSync(perchFile, 'utf8'), kept, 'the redirected switch leaves ~/.perch alone');
          await hub.close(pinnedKey);
        } finally {
          delete process.env.PERCH_CLI_SETTINGS_DIR;
        }
      }
    } else if (scenario === 'home-bin') {
      for (const engine of engines) {
        const row = discovered.find(item => item.id === `acp:${engine.key}`);
        assert.equal(row.installed, true, `${engine.command} must be found in ~/.local/bin`);
        assert.equal(row.version, '7.8.9');
      }
      for (const engine of engines) {
        const backendId = `acp:${engine.key}`;
        const key = await hub.start({ backendId, target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
        assert.equal(key, `${backendId}/local-session`);
        await hub.close(key);
      }
      assert.equal(process.env.PATH, bin, 'preset wrapping must not mutate process.env.PATH');
      for (const engine of engines) {
        const calls = log().filter(entry => entry.command === engine.command && entry.argv).map(entry => entry.argv);
        assert.ok(calls.some(argv => argv[0] === 'acp'), `${engine.command} started from ~/.local/bin`);
        assert.deepEqual(calls, [...discoveryArgs(engine), ['acp']]);
      }
    } else if (scenario === 'permissions-autoapprove') {
      const sessionModes = await import(new URL(sources[source].replace('hub.js', 'session-modes.js'), import.meta.url));
      assert.equal(sessionModes.isAutoApprovablePermission({ requestId: '1', callKind: 'think' }), false);
      assert.equal(sessionModes.isAutoApprovablePermission({ requestId: '2', callKind: 'other' }), false);
      assert.equal(sessionModes.isAutoApprovablePermission({ requestId: '3', callKind: 'edit' }), true);
      assert.equal(sessionModes.isAutoApprovablePermission({ requestId: '4' }), true);

      // Synthetic bypass still enables auto-approve for non-Perch backends,
      // but think/other permission prompts must reach the user.
      const backendId = 'acp:devin';
      const key = await hub.start({ backendId, target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
      assert.ok((await hub.capabilities(key)).modes.options.some(option => option.id === 'bypassPermissions'));
      const switched = await hub.setMode(key, 'bypassPermissions');
      assert.deepEqual(switched, { mode: 'bypassPermissions', synthetic: true });
      assert.equal((await hub.capabilities(key)).syntheticBypass, true);

      const requests = [];
      const settled = [];
      const ended = Promise.withResolvers();
      const view = hub.attach(key, message => {
        if (message.op !== 'events') return;
        for (const event of message.events) {
          if (event.type === 'permission.request') requests.push(event.request);
          if (event.type === 'permission.settled') settled.push(event.requestId);
          if (event.type === 'turn.end') ended.resolve(event.reason.kind);
        }
      });
      try {
        assert.equal((await hub.submit(key, { text: 'kinds', clientMessageId: 'kinds-1' })).accepted, true);
        const deadline = Date.now() + 5000;
        while (Date.now() < deadline) {
          if (requests.some(r => r.callKind === 'think') && requests.some(r => r.callKind === 'other') &&
              log().some(e => e.approved === 'approval-edit')) break;
          await new Promise(resolve => setTimeout(resolve, 25));
        }
        assert.deepEqual(requests.map(r => r.callKind).sort(), ['other', 'think']);
        assert.deepEqual(settled, [], 'think/other permissions must not be auto-settled');
        for (const request of requests) {
          hub.respondPermission(key, request.requestId, { kind: 'reject' });
        }
        assert.equal(await ended.promise, 'completed');
        const answers = log().filter(e => e.approved).map(e => [e.approved, e.optionId]);
        assert.deepEqual(answers.sort(), [
          ['approval-edit', 'yes-once'], ['approval-other', 'deny-once'], ['approval-think', 'deny-once'],
        ]);
      } finally {
        view.detach();
      }
    } else if (scenario === 'guards') {
      const { agentFailure } = await import(new URL(sources[source].replace('hub.js', 'commands.js'), import.meta.url));
      assert.equal(agentFailure(Object.assign(new Error('u'), { code: 'unsupported' })).code, 'unsupported');
      assert.equal(agentFailure(Object.assign(new Error('l'), { code: 'login-required' })).code, 'login-required');
      assert.equal(agentFailure(Object.assign(new Error('fs'), { code: 'ENOENT' })).code, 'failed');

      await rows();
      // C7: no session/list capability is an error with code 'unsupported', never an empty list.
      await assert.rejects(hub.sessions('acp:kiro', { cwd: fixtureRoot }), error => error.code === 'unsupported');
      const commands = createAgentCommands(hub);
      const catalogFailure = await runAgentCommand(commands, { op: 'sessions', backend: 'acp:kiro', cwd: fixtureRoot });
      assert.equal(catalogFailure.ok, false);
      assert.equal(catalogFailure.error.code, 'unsupported');

      // C4: ACP -32000 during session setup surfaces code 'login-required' through hub and commands.
      writeFileSync(join(fixtureRoot, 'require-login'), '1');
      await assert.rejects(hub.start({ backendId: 'acp:kiro', target: { kind: 'create', cwd: fixtureRoot } }),
        error => error.code === 'login-required');
      const openFailure = await runAgentCommand(commands,
        { op: 'open', backend: 'acp:kiro', target: { kind: 'create', cwd: fixtureRoot } });
      assert.equal(openFailure.ok, false);
      assert.equal(openFailure.error.code, 'login-required');
      unlinkSync(join(fixtureRoot, 'require-login'));

      // C3: external-only authMethods expose auth status without a fake login entry.
      writeFileSync(join(fixtureRoot, 'external-auth'), '1');
      const kiroKey = await hub.start({ backendId: 'acp:kiro', target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
      assert.deepEqual((await hub.capabilities(kiroKey)).auth, { login: false });
      assert.equal((await hub.auth(kiroKey, 'status')).login, false);
      await assert.rejects(hub.auth(kiroKey, 'login'), { code: 'unsupported' });
      await hub.close(kiroKey);
      unlinkSync(join(fixtureRoot, 'external-auth'));

      // C7: missing updatedAt is omitted instead of becoming 1970 epoch 0.
      writeFileSync(join(fixtureRoot, 'allow-list'), '1');
      const catalog = await hub.sessions('acp:perch', { cwd: fixtureRoot });
      unlinkSync(join(fixtureRoot, 'allow-list'));
      const undated = catalog.find(row => row.id === 's-no-date');
      const dated = catalog.find(row => row.id === 's-dated');
      assert.ok(undated && dated);
      assert.equal(Object.hasOwn(undated, 'updatedAt'), false);
      assert.equal(dated.updatedAt, Date.parse('2026-05-06T07:08:09Z'));

      // Live connection without session/list also rejects unsupported.
      const devinKey = await hub.start({ backendId: 'acp:devin', target: { kind: 'create', cwd: fixtureRoot }, locale: 'en' });
      await assert.rejects(hub.sessions('acp:devin', { cwd: fixtureRoot }), error => error.code === 'unsupported');

      // C10: MCP rows say 'unknown' rather than implying a connection state; other lists stay empty.
      const inv = await hub.inventory(devinKey);
      assert.ok(inv.mcpServers.some(server => server.name === 'peers'));
      assert.ok(inv.mcpServers.every(server => server.status === 'unknown'));
      assert.deepEqual(inv.skills, []);
      assert.deepEqual(inv.subagents, []);
      assert.deepEqual(inv.instructionFiles, []);
      assert.equal((await hub.capabilities(devinKey)).subagents, false);

      // C9: legacy session/set_model cannot confirm a switch with a mismatching or absent field.
      assert.equal((await hub.capabilities(devinKey)).models.current, 'devin/one');
      const replyMode = join(fixtureRoot, 'model-reply');
      writeFileSync(replyMode, 'empty');
      await hub.setModel(devinKey, 'devin/two');
      assert.equal((await hub.capabilities(devinKey)).models.current, 'devin/one');
      writeFileSync(replyMode, 'mismatch-modelId');
      assert.equal((await hub.setModel(devinKey, 'devin/two')).kind, 'refused');
      assert.equal((await hub.capabilities(devinKey)).models.current, 'devin/one');
      writeFileSync(replyMode, 'mismatch-models');
      assert.equal((await hub.setModel(devinKey, 'devin/two')).kind, 'refused');
      assert.equal((await hub.capabilities(devinKey)).models.current, 'devin/one');
      writeFileSync(replyMode, 'mismatch-secondary');
      assert.equal((await hub.setModel(devinKey, 'devin/two')).kind, 'refused');
      assert.equal((await hub.capabilities(devinKey)).models.current, 'devin/one');
      writeFileSync(replyMode, 'confirm');
      assert.equal((await hub.setModel(devinKey, 'devin/two')).kind, 'switched');
      assert.equal((await hub.capabilities(devinKey)).models.current, 'devin/two');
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
        assert.equal((await hub.capabilities(builtinKey)).models.current, engine.key === 'perch' ? 'standard' : `${engine.command}/one`);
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

async function exited(pid, ms = 3000) {
  const deadline = Date.now() + ms;
  while (Date.now() < deadline) {
    try {
      process.kill(pid, 0);
    } catch (error) {
      if (error.code === 'ESRCH') return true;
    }
    await new Promise(resolve => setTimeout(resolve, 25));
  }
  return false;
}

async function assertProcessGroupCleanup(source, t) {
  const vendorUrl = new URL(sources[source].replace('lib/agents/hub.js', 'lib/vendor/agent-backends/agent-backends.mjs'), import.meta.url);
  const { createAcpBackend } = await import(vendorUrl);
  const root = mkdtempSync(join(tmpdir(), 'pocket-acp-group-'));
  const pidsFile = join(root, 'pids.json');
  const grandchildScript = join(root, 'grandchild.cjs');
  const parentScript = join(root, 'parent.cjs');
  writeFileSync(grandchildScript, `
process.on('SIGTERM', () => {});
setInterval(() => {}, 1000);
`);
  writeFileSync(parentScript, `
const { spawn } = require('node:child_process');
const { writeFileSync } = require('node:fs');
const { createInterface } = require('node:readline');
process.on('SIGTERM', () => {});
setInterval(() => {}, 1000);
// Same process group (no detached); stdio ignored so grandchild never holds our pipes.
const grandchild = spawn(process.execPath, [${JSON.stringify(grandchildScript)}], { stdio: 'ignore' });
writeFileSync(${JSON.stringify(pidsFile)}, JSON.stringify({ parent: process.pid, child: grandchild.pid }));
const send = (id, result) => console.log(JSON.stringify({ jsonrpc: '2.0', id, result }));
createInterface({ input: process.stdin }).on('line', line => {
  const { id, method } = JSON.parse(line);
  if (method === 'initialize') return send(id, { protocolVersion: 1, agentCapabilities: {} });
  if (method === 'session/new') return send(id, { sessionId: 'pg-session' });
});
`);
  t.after(() => {
    try {
      const pids = JSON.parse(readFileSync(pidsFile, 'utf8'));
      try { process.kill(-pids.parent, 'SIGKILL'); } catch {}
      try { process.kill(pids.child, 'SIGKILL'); } catch {}
    } catch {}
    rmSync(root, { recursive: true, force: true });
  });

  const running = pid => {
    try {
      const stat = readFileSync(`/proc/${pid}/stat`, 'utf8');
      return stat[stat.lastIndexOf(')') + 2] !== 'Z';
    } catch { return false; }
  };
  const backend = createAcpBackend({ key: 'group-test', label: 'Group test', command: process.execPath, args: [parentScript] });
  const session = await backend.open({ kind: 'create', cwd: root }, {
    cwd: root, locale: () => 'en', debug() {}, warn() {}, stderr() {},
  });
  const pids = JSON.parse(readFileSync(pidsFile, 'utf8'));
  assert.ok(running(pids.parent), 'fake CLI parent must be running');
  assert.ok(running(pids.child), 'fake CLI grandchild must be running');
  const started = Date.now();
  await session.dispose();
  const elapsed = Date.now() - started;
  assert.ok(elapsed >= 1500, `SIGTERM-ignoring group must reach the SIGKILL grace timer (${elapsed}ms)`);
  assert.ok(elapsed < 3800, `SIGKILL must end the group before the deadline fallback (${elapsed}ms)`);
  const deadline = Date.now() + 4000;
  while (Date.now() < deadline && (running(pids.parent) || running(pids.child))) {
    await new Promise(resolve => setTimeout(resolve, 50));
  }
  assert.equal(running(pids.parent), false, `parent ${pids.parent} survived dispose`);
  assert.equal(running(pids.child), false, `grandchild ${pids.child} survived dispose`);
}

function fakeCli(logFile, scenario, fixtureRoot) {
  return `#!${process.execPath}
const { appendFileSync, existsSync, readFileSync } = require('node:fs');
const { basename, join } = require('node:path');
const { createInterface } = require('node:readline');
const command = basename(process.argv[1]);
const argv = process.argv.slice(2);
const fixtureRoot = ${JSON.stringify(fixtureRoot)};
const marker = name => existsSync(join(fixtureRoot, name));
const record = value => appendFileSync(${JSON.stringify(logFile)}, JSON.stringify({ command, pid: process.pid, ...value }) + '\\n');
record({ argv, cwd: process.cwd() });
if (argv.length === 1 && argv[0] === '--version') {
  console.log(command + ' 7.8.9');
  process.exit(0);
}
if (command === 'kiro-cli' && argv.join(' ') === 'whoami --format json') {
  console.log(JSON.stringify({ accountType: 'BuilderId', email: 'test@example.invalid' }));
  process.exit(0);
}
if (argv[0] !== 'acp' || (!command.startsWith('legacy-') && argv.length !== 1)) process.exit(64);
const send = (id, result) => console.log(JSON.stringify({ jsonrpc: '2.0', id, result }));
const chunk = text => console.log(JSON.stringify({ jsonrpc: '2.0', method: 'session/update', params: {
  sessionId: 'local-session', update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text } },
} }));
// Like Perch 2.4: the model comes from the CLI's settings at session/new and
// session/load, never from ACP; a manual pin wins over the tier.
const perch = command === 'perch';
const perchLoaded = via => {
  const settingsDir = process.env.PERCH_CLI_SETTINGS_DIR || join(process.env.HOME, '.perch');
  let settings = {};
  try { settings = JSON.parse(readFileSync(join(settingsDir, 'cli-settings.json'), 'utf8')) ?? {}; } catch {}
  const loaded = (typeof settings.manualModelOptionId === 'string' && settings.manualModelOptionId) || settings.roostChoice || 'standard';
  record({ via, loaded, home: process.env.HOME, settingsDir: process.env.PERCH_CLI_SETTINGS_DIR ?? null });
};
const modes = perch ? {
  currentModeId: 'default',
  availableModes: ['default', 'auto_review', 'take_the_wheel', 'plan'].map(id => ({ id, name: id })),
} : {
  currentModeId: 'ask',
  availableModes: [{ id: 'ask', name: 'Ask' }, { id: 'edit', name: 'Edit' }],
};
const permOptions = [
  { optionId: 'yes-once', kind: 'allow_once', name: 'Allow' },
  { optionId: 'deny-once', kind: 'reject_once', name: 'Reject' },
];
const askPermission = (id, callId, title, kind) => console.log(JSON.stringify({
  jsonrpc: '2.0', id, method: 'session/request_permission',
  params: { sessionId: 'local-session', toolCall: { toolCallId: callId, title, ...(kind ? { kind } : {}) }, options: permOptions },
}));
const kindAnswers = new Set();
let pending, reply;
createInterface({ input: process.stdin }).on('line', line => {
  const { id, method, params, result } = JSON.parse(line);
  if (id === 'approval' && !method) {
    if (result?.outcome?.outcome !== 'selected' || result.outcome.optionId !== 'deny-once') process.exit(65);
    chunk(reply);
    return send(pending, { stopReason: 'end_turn' });
  }
  if (typeof id === 'string' && id.startsWith('approval-') && !method) {
    record({ approved: id, optionId: result?.outcome?.optionId ?? null });
    kindAnswers.add(id);
    if (!kindAnswers.has('done') && kindAnswers.size === 3) {
      kindAnswers.add('done');
      chunk(reply);
      send(pending, { stopReason: 'end_turn' });
    }
    return;
  }
  record({ method, params });
  if (method === 'initialize') return send(id, {
    protocolVersion: 1,
    agentCapabilities: {
      ...(marker('allow-list') ? { sessionCapabilities: { list: {} } } : {}),
      ...(perch ? { loadSession: true } : {}),
    },
    authMethods: marker('external-auth') ? [{ id: 'term', name: 'Terminal sign-in', type: 'terminal' }] : [],
  });
  if (method === 'session/new' && marker('require-login')) {
    return console.log(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32000, message: 'Authentication required' } }));
  }
  if (method === 'session/new') {
    if (perch) {
      perchLoaded(method);
      return send(id, { sessionId: 'local-session', modes });
    }
    return send(id, {
      sessionId: 'local-session',
      models: {
        currentModelId: command + '/one',
        availableModels: ['one', 'two'].map(model => ({ modelId: command + '/' + model, name: model })),
      },
      modes,
    });
  }
  if (method === 'session/load' && perch) {
    if (marker('fail-load')) {
      return console.log(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32603, message: 'load failed' } }));
    }
    perchLoaded(method);
    // The saved conversation is replayed before the answer.
    for (const [sessionUpdate, text] of [['user_message_chunk', 'replayed question'], ['agent_message_chunk', 'replayed answer']]) {
      console.log(JSON.stringify({ jsonrpc: '2.0', method: 'session/update', params: {
        sessionId: params.sessionId, update: { sessionUpdate, content: { type: 'text', text } },
      } }));
    }
    return send(id, { modes });
  }
  if (method === 'session/list') {
    if (!marker('allow-list')) {
      return console.log(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32601, message: 'list unsupported' } }));
    }
    return send(id, { sessions: [
      { sessionId: 's-no-date', cwd: params.cwd || fixtureRoot, title: 'Undated' },
      { sessionId: 's-dated', cwd: params.cwd || fixtureRoot, title: 'Dated', updatedAt: '2026-05-06T07:08:09Z' },
    ] });
  }
  if (method === 'session/set_model' && !perch) {
    const modeFile = join(fixtureRoot, 'model-reply');
    const replyMode = existsSync(modeFile) ? readFileSync(modeFile, 'utf8').trim() : 'confirm';
    if (replyMode === 'empty') return send(id, {});
    if (replyMode === 'mismatch-modelId') return send(id, { modelId: 'other/model' });
    if (replyMode === 'mismatch-models') return send(id, { models: { currentModelId: 'other/model' } });
    if (replyMode === 'mismatch-secondary') return send(id, { currentModelId: params.modelId, modelId: 'other/model' });
    return send(id, { currentModelId: params.modelId });
  }
  if (method === 'session/set_mode') {
    if (params.modeId === 'bypassPermissions') {
      return console.log(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32602, message: 'Unknown mode' } }));
    }
    return send(id, {});
  }
  if (method === 'session/prompt') {
    pending = id;
    reply = params.prompt[0].text;
    chunk(command + ': ');
    if (reply === 'stop here') return;
    if (reply === 'kinds') {
      askPermission('approval-think', 'fixture-think', 'Plan step review', 'think');
      askPermission('approval-other', 'fixture-other', 'Follow-up choice', 'other');
      askPermission('approval-edit', 'fixture-kind-edit', 'Regular edit', 'edit');
      return;
    }
    return askPermission('approval', 'fixture-edit', 'Fixture edit');
  }
  if (method === 'session/cancel') return send(pending, { stopReason: 'cancelled' });
  if (id !== undefined) console.log(JSON.stringify({ jsonrpc: '2.0', id, error: { code: -32601, message: method } }));
});
`;
}
