// ACP process-tree teardown on Windows, unanswered session/cancel timeout
// recovery, and byte-identity of the vendored agent-backends bundle across
// agent-host and bridge.
//   node --test runtime/tests/agent-host-acp-lifecycle.test.mjs
import assert from 'node:assert/strict';
import { existsSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import fs from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { test } from 'node:test';
import { setTimeout as delay } from 'node:timers/promises';
import { AgentHub } from '../agent-host/lib/agents/hub.js';
import { createAgentCommands, runAgentCommand } from '../agent-host/lib/agents/commands.js';

function directory() {
  const root = mkdtempSync(join(tmpdir(), 'dsh-acp-lifecycle-'));
  return {
    root,
    remove: () => fs.rm(root, { recursive: true, force: true, maxRetries: 10, retryDelay: 100 }),
  };
}

function alive(pid) {
  try {
    process.kill(pid, 0);
    return true;
  } catch (error) {
    if (error.code !== 'ESRCH') throw error;
    return false;
  }
}

async function until(check, timeout = 3000) {
  const deadline = Date.now() + timeout;
  while (!check()) {
    assert.ok(Date.now() < deadline, `Timed out: ${check}`);
    await delay(10);
  }
}

async function startHeldAcp(t, wrapper = false) {
  const { root, remove } = directory();
  const hub = new AgentHub({ dataRoot: root });
  const agent = join(root, 'agent.cjs');
  const script = join(root, 'agent.cmd');
  const pidFile = join(root, 'pids');
  t.after(async () => {
    await hub.dispose();
    // Release fixture processes even when the tree-reaping assertion fails.
    rmSync(agent, { force: true });
    await remove();
  });
  writeFileSync(agent, String.raw`
    const pids = [process.pid];
    const hold = 'setInterval(() => { if (!require("node:fs").existsSync("agent.cjs")) process.exit(); }, 50)';
    if (process.argv[2] === 'tree') {
      const worker = require('node:child_process').spawn(process.execPath, ['-e', hold], { stdio: 'ignore', windowsHide: true });
      pids.push(worker.pid);
    }
    require('node:fs').writeFileSync('pids', JSON.stringify(pids));
    setInterval(() => { if (!require('node:fs').existsSync('agent.cjs')) process.exit(); }, 50);
    require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
      const { id, method } = JSON.parse(line);
      if (method === 'session/cancel') require('node:fs').writeFileSync('cancelled', 'yes');
      const result = method === 'initialize' ? { protocolVersion: 1, agentCapabilities: {} } : method === 'session/new' ? { sessionId: 'held' } : null;
      if (result) process.stdout.write(JSON.stringify({ jsonrpc: '2.0', id, result }) + '\n');
    });
  `);
  if (wrapper) writeFileSync(script, `@echo off\r\n"${process.execPath}" "${agent}" tree\r\n`);
  const { id } = await hub.addCustomAgent({
    label: 'Held',
    command: wrapper ? script : process.execPath,
    args: wrapper ? [] : [agent],
  });
  const open = () => hub.start({ backendId: id, target: { kind: 'create', cwd: root } });
  const key = await open();
  const pids = JSON.parse(readFileSync(pidFile, 'utf8'));
  return { hub, root, key, pids, open };
}

test('vendored agent-backends bundle matches byte for byte between agent-host and bridge', () => {
  const host = new URL('../agent-host/lib/vendor/agent-backends/', import.meta.url);
  const bridge = new URL('../bridge/dsh-go-bridge/lib/vendor/agent-backends/', import.meta.url);
  for (const file of ['agent-backends.mjs', 'manifest.json']) {
    assert.ok(readFileSync(new URL(file, host)).equals(readFileSync(new URL(file, bridge))), file);
  }
});

test('Windows cmd wrapper, real ACP agent, and worker child terminate together on close', { skip: process.platform !== 'win32' }, async t => {
  const { hub, key, pids } = await startHeldAcp(t, true);
  assert.equal(pids.length, 2);
  assert.ok(pids.every(alive));
  await hub.close(key);
  await until(() => !pids.some(alive));
});

test('ignored ACP session/cancel times out, ends the turn, terminates the stuck agent, and allows reopening', { timeout: 25000 }, async t => {
  const { hub, root, key, pids, open } = await startHeldAcp(t);
  const events = [];
  assert.equal((await hub.submit(key, { text: 'hold', clientMessageId: 'a' })).accepted, true);
  const { instanceId, activeTurn } = hub.attach(key, message => events.push(...message.events ?? []));
  assert.equal((await hub.cancel(key, 'user', { instanceId, turnToken: activeTurn.turnToken })).outcome, 'confirmed');
  await until(() => existsSync(join(root, 'cancelled')));
  assert.ok(alive(pids[0]));
  await until(() => !hub.liveSessions().length, 20000);
  await until(() => !alive(pids[0]), 3000);
  assert.equal(alive(pids[0]), false);
  assert.equal(events.filter(event => event.type === 'turn.end').length, 1);
  assert.equal(await open(), key);
  assert.equal((await hub.submit(key, { text: 'new', clientMessageId: 'b' })).accepted, true);
});

// Real JSON-RPC stdio; only the CLI is replaced. Keep all provider calls offline.
// Pi extension.select often has multiple "allow_once" or "reject_once"
// choices. Exercise the two wire entry points through the real ACP pipe.
function permissionCli() {
  const send = body => console.log(JSON.stringify({ jsonrpc: '2.0', ...body }));
  const sessionId = 'choices', answers = [];
  let prompt;
  const ask = () => {
    const index = answers.length;
    if (index === 10) {
      send({ method: 'session/update', params: { sessionId, update: {
        sessionUpdate: 'agent_message_chunk', content: { type: 'text', text: JSON.stringify(answers) },
      } } });
      return send({ id: prompt, result: { stopReason: 'end_turn' } });
    }
    const options = ['allow_once', 'allow_once', 'reject_once', 'reject_once', 'allow_always']
      .map((kind, n) => ({ kind, name: 'Choice ' + n, optionId: 'choice-' + n }));
    if (index === 8) options[2].optionId = 'choice-1'; // duplicate across kinds
    if (index === 9) options.splice(1, 1); // legacy: unambiguous allow-once
    send({ id: 'ask-' + index, method: 'session/request_permission', params: { sessionId, options,
      toolCall: { toolCallId: 'pi-ui-' + index, title: 'Select', kind: 'other', rawInput: { method: 'select' } },
    } });
  };
  require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
    const { id, method, result } = JSON.parse(line);
    if (method === 'initialize') return send({ id, result: { protocolVersion: 1 } });
    if (method === 'session/new') return send({ id, result: { sessionId } });
    if (method === 'session/prompt') prompt = id;
    else if (id === 'ask-' + answers.length) answers.push(result.outcome.optionId ?? result.outcome.outcome);
    else process.exit(2);
    ask();
  });
}

test('ACP chat and Hive preserve exact permission choices and never guess ambiguous grants', { timeout: 10000 }, async t => {
  const { root, remove } = directory();
  const hub = new AgentHub({ dataRoot: root, load: async () => ({
    claudeBackend: { id: 'claude' }, codexBackend: { id: 'codex' },
    ACP_PRESETS: [{ key: 'pi', label: 'Pi', command: process.execPath, args: ['-e', '(' + permissionCli.toString() + ')()'] }],
    createAcpBackend: vendor.createAcpBackend,
  }) });
  t.after(async () => { await hub.dispose(); await remove(); });
  const key = await hub.start({ backendId: 'acp:pi', target: { kind: 'create', cwd: root } });
  const events = [], commands = createAgentCommands(hub);
  const view = hub.attach(key, message => events.push(...message.events ?? []));
  const of = type => events.filter(e => e.type === type);
  await hub.submit(key, { text: 'select', clientMessageId: 'test' }, 'turn', view.instanceId);
  const answers = [
    { kind: 'allow-once', optionId: 'choice-1' }, { kind: 'reject', optionId: 'choice-3' },
    'choice-1', 'choice-3', { kind: 'allow-always', optionId: 'choice-4' },
    { kind: 'allow-once' }, { kind: 'allow-always', optionId: 'choice-0' },
    { kind: 'allow-once', optionId: 'missing' }, 'choice-1', { kind: 'allow-once' },
  ];
  for (const [index, decision] of answers.entries()) {
    await until(() => of('permission.request').length > index);
    const { requestId } = of('permission.request')[index].request;
    if (index === 9) {
      const invalid = { kind: 'allow-once', optionId: '' };
      const reply = await runAgentCommand(commands, { op: 'permission', key, requestId, decision: invalid });
      assert.equal(reply.error?.code, 'bad-request');
    }
    const action = typeof decision === 'string' ? { op: 'ask-answer', key, ask: requestId, option: decision } :
      { op: 'permission', key, requestId, decision };
    assert.equal((await runAgentCommand(commands, action)).ok, true);
  }
  await until(() => of('turn.end').length > 0);
  assert.deepEqual(JSON.parse(of('assistant.message')[0].blocks[0].text), [
    'choice-1', 'choice-3', 'choice-1', 'choice-3', 'choice-4',
    'cancelled', 'cancelled', 'cancelled', 'cancelled', 'choice-0',
  ]);
  view.detach();
});

function coldCli() {
  const kind = process.argv[1];
  let prompts = 0;
  const send = body => console.log(JSON.stringify({ jsonrpc: '2.0', ...body }));
  const banner = 'Pi startup\n';
  const chunk = (text, sessionId = 'fresh', _meta) => send({ method: 'session/update', params: {
    sessionId, update: { sessionUpdate: 'agent_message_chunk', content: { type: 'text', text }, _meta },
  } });
  require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
    const { id, method } = JSON.parse(line);
    if (method === 'initialize') return send({ id, result: { protocolVersion: 1 } });
    if (method === 'session/new') {
      chunk('wrong session', 'stale');
      if (kind === 'early') chunk(banner);
      send({ id, result: { sessionId: kind === 'blank' ? '  ' : 'fresh',
        _meta: { piAcp: { startupInfo: banner } } } });
      if (kind === 'pi') chunk(banner);
      if (kind === 'qwen') chunk('background finished', 'fresh',
        { qwenDiscreteMessage: true, source: 'background_notification' });
      return send({ method: 'session/update', params: { sessionId: 'fresh',
        update: { sessionUpdate: 'available_commands_update', availableCommands: [{ name: 'test', description: 'ready' }] } } });
    }
    if (method !== 'session/prompt') process.exit(2);
    if (++prompts === 1 && kind === 'late') chunk(banner);
    // Repeating the same text is real output, even if it matches the startup banner.
    chunk(prompts === 1 ? banner : 'second reply');
    send({ id, result: { stopReason: 'end_turn' } });
  });
}

const { loadBundledBackends } = await import('../agent-host/lib/agents/terminal-acp.js');
const vendor = await loadBundledBackends();
for (const kind of [...vendor.ACP_PRESETS.map(entry => entry.key), 'dsh', 'custom', 'early', 'late', 'blank']) {
  test(`cold ${kind}: bind notifications, then deliver both turns exactly once`, { timeout: 12_000 }, async t => {
    const { root, remove } = directory();
    const engine = ['early', 'late', 'blank'].includes(kind) ? 'pi' : kind;
    const hub = new AgentHub({ dataRoot: root, idleMs: 0, peers: [], load: async () => ({
      claudeBackend: { id: 'claude' }, codexBackend: { id: 'codex' },
      ACP_PRESETS: vendor.ACP_PRESETS,
      createAcpBackend: spec => vendor.createAcpBackend({
        key: spec.key, label: spec.label, command: process.execPath,
        args: ['-e', '(' + coldCli.toString() + ')()', kind],
      }),
    }) });
    t.after(async () => { await hub.dispose(); await remove(); });
    const backendId = engine === 'custom' ? (await hub.addCustomAgent({
      label: 'Fixture', command: process.execPath, args: [],
    })).id : 'acp:' + engine;
    const open = () => hub.start({ backendId, target: { kind: 'create', cwd: root } });
    if (kind === 'blank') {
      await assert.rejects(open(), /no session id/);
      assert.equal(hub.liveSessions().length, 0);
      return;
    }
    const key = await open();
    const view = await hub.view(key);
    const events = [];
    const attachment = hub.attach(key, message => events.push(...message.events ?? []));
    events.unshift(...attachment.events);
    const of = type => events.filter(e => e.type === type);
    await until(() => of('commands.changed').length > 0);
    assert.equal(hub.liveSessions()[0].activeTurn, null);
    assert.equal(of('turn.start').length, 0);
    assert.equal(of('session.ready')[0].startupInfo, engine === 'pi' ? 'Pi startup' : undefined);
    if (kind === 'qwen') assert.ok(of('notice').some(e => e.text === 'background finished'));
    for (let turn = 1; turn <= 2; turn++) {
      const input = { text: 'hello', clientMessageId: 'msg-' + turn };
      for (let tryNo = 0; tryNo < 2; tryNo++) {
        assert.equal((await hub.submit(key, input, 'turn', view.instanceId)).accepted, true);
      }
      await until(() => of('turn.end').length >= turn);
      assert.equal(of('turn.start').length, turn);
      assert.equal(of('user.message').length, turn);
      assert.equal(of('turn.end').length, turn);
      assert.equal(of('turn.end').at(-1).reason.kind, 'completed');
      assert.equal(hub.liveSessions()[0].status, 'idle');
    }
    assert.deepEqual(of('assistant.message').map(event => event.blocks.map(block => block.text).join('').trim()), ['Pi startup', 'second reply']);
    attachment.detach();
    assert.equal(hub.liveSessions().length, 0);
  });
}
