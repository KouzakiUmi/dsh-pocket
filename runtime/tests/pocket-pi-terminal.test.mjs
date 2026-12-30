// Real JSON-RPC stdio. The child reproduces pi-acp 0.0.36 notifications
// without a model, shell, account or terminal RPC.
import assert from 'node:assert/strict';
import { test } from 'node:test';
import { createAcpBackend } from '../agent-host/lib/vendor/agent-backends/agent-backends.mjs';

function cli() {
  const sessionId = 'pi-shell';
  const send = body => console.log(JSON.stringify({ jsonrpc: '2.0', ...body }));
  const update = body => send({ method: 'session/update', params: { sessionId, update: body } });
  const change = (toolCallId, body) => update({ sessionUpdate: 'tool_call_update', toolCallId, ...body });
  const start = (id, title, extra) => update({
    sessionUpdate: 'tool_call', toolCallId: id, title, status: 'in_progress', kind: 'execute',
    content: [{ type: 'terminal', terminalId: id }],
    _meta: { terminal_info: { terminal_id: id, cwd: '/work' } }, ...extra,
  });
  const output = (id, data, options = {}) => {
    const { terminal_id = id, exit_code, signal = null, status = exit_code == null ? 'in_progress' : 'completed' } = options;
    change(id, { status, _meta: {
      ...data ? { terminal_output: { terminal_id, data } } : {},
      ...exit_code != null || signal ? { terminal_exit: { terminal_id, exit_code, signal } } : {},
    } });
  };
  let awaitingApproval;
  require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
    const { id, method, params, result } = JSON.parse(line);
    if (id === 'permission') {
      if (result?.outcome?.optionId !== 'no') process.exit(4);
      output('ask', 'declined', { status: 'failed', exit_code: 1 });
      return send({ id: awaitingApproval, result: { stopReason: 'end_turn' } });
    }
    const reply = result => send({ id, result });
    if (method === 'initialize') return reply({ protocolVersion: 1, agentCapabilities: { loadSession: true } });
    if (method === 'session/new') return reply({ sessionId });
    if (method === 'session/load') {
      update({ sessionUpdate: 'user_message_chunk', content: { type: 'text', text: 'old' } });
      // Completed *before* terminal output. The raw arguments win over the label.
      start('old', 'not the command', { status: 'completed', rawInput: { command: 'ls -l', timeout: 5 } });
      output('old', '历史\n', { exit_code: 0 });
      return reply({});
    }
    if (method !== 'session/prompt') process.exit(3);
    switch (params.prompt[0].text) {
      case 'live':
        start('a', 'bash', { status: 'pending' });
        change('a', { kind: 'execute', status: 'pending', title: 'printf part' });
        change('a', { kind: 'execute', status: 'in_progress', title: 'cd /work\nprintf 完整' });
        start('b', 'exit 7');
        output('a', '一行\n');
        output('b', '错误\n');
        output('a', 'wrong', { terminal_id: 'b', exit_code: 9 });
        output('a', '一行\n');
        output('b', '\nCommand exited with code 7', { status: 'failed', exit_code: 1 });
        output('a', '', { exit_code: 0 });
        output('a', 'late', { exit_code: 1 });
        break;
      case 'approval':
        start('ask', 'display only');
        awaitingApproval = id;
        return send({ id: 'permission', method: 'session/request_permission', params: {
          sessionId, toolCall: { toolCallId: 'ask', title: 'permission', kind: 'execute' },
          options: [{ optionId: 'no', name: 'Decline', kind: 'reject_once' }],
        } });
      case 'guards':
        start('foreign', 'label', { _meta: { terminal_info: { terminal_id: 'other' } } });
        start('mismatch', 'label', { content: [{ type: 'terminal', terminalId: 'other' }] });
        start('read', 'label', { kind: 'read' });
        for (const token of ['foreign', 'mismatch', 'read']) output(token, 'secret', { exit_code: 2 });
        break;
      case 'stop':
        start('pending', 'partial', { status: 'pending' });
        start('stop', 'sleep 5');
        output('stop', 'partial output');
        return reply({ stopReason: 'cancelled' });
      case 'status':
        start('signal', 'sleep 1');
        output('signal', 'stopped', { signal: 'SIGTERM', exit_code: null, status: 'completed' });
        start('code', 'false');
        output('code', 'failed', { exit_code: 2 });
        start('real', 'test');
        output('real', 'failed', { status: 'failed', exit_code: 1 });
        break;
      case 'rolling':
        start('bytes', 'cat bytes');
        output('bytes', 'a'.repeat(51200));
        output('bytes', 'b'.repeat(51200));
        output('bytes', '\n\n[Showing last 50KB of line 1 (line is 100KB). Full output: /tmp/log]', { exit_code: 0 });
        start('lines', 'cat lines');
        output('lines', 'old\n'.repeat(2000));
        output('lines', 'new\n'.repeat(1999) + 'last');
        output('lines', '', { exit_code: 0 });
        break;
      case 'long':
        start('long', 'cat file');
        output('long', '前'.repeat(30000));
        output('long', '🧪'.repeat(12000));
        output('long', '\n[Full output: /tmp/long]', { exit_code: 0 });
        break;
    }
    reply({ stopReason: 'end_turn' });
  });
}

async function open(t, key = 'pi', kind = 'create') {
  const cwd = process.cwd();
  const backend = createAcpBackend({ key, label: key, command: process.execPath, args: ['-e', '(' + cli.toString() + ')()'] });
  const session = await backend.open({ kind, cwd, sessionId: 'pi-shell' }, { cwd, locale: () => 'en', debug() {} });
  t.after(() => session.dispose());
  return session;
}

async function turn(session, text, approvals = []) {
  const events = [];
  const end = Promise.withResolvers();
  const off = session.subscribe(batch => {
    events.push(...structuredClone(batch));
    for (const event of batch) {
      if (event.type === 'permission.request') {
        approvals.push(event.request);
        session.capabilities.permissions.respond(event.request.requestId, { kind: 'reject' });
      }
      if (event.type === 'turn.end') end.resolve();
    }
  });
  assert.equal((await session.submit({ text, clientMessageId: text }, 'turn')).accepted, true);
  await end.promise;
  off();
  return events.filter(event => event.type.startsWith('tool.'));
}

test('Pi emits one live card per terminal, with command and verbatim deltas isolated by id', { timeout: 6000 }, async t => {
  const session = await open(t);
  const events = await turn(session, 'live');
  const mine = events.filter(event => event.callId === 'a');
  assert.deepEqual(mine.map(event => event.type), ['tool.call', 'tool.output', 'tool.output', 'tool.result']);
  assert.equal(mine[0].presentation.command, 'cd /work\nprintf 完整');
  assert.deepEqual(JSON.parse(mine[0].argsJson), {});
  assert.equal(mine[1].text, '一行\n');
  assert.equal(mine[2].text, '一行\n');
  assert.equal(mine[3].presentation.output, '一行\n一行\n');
  assert.equal(mine[3].presentation.exitCode, 0);
  assert.equal(mine[3].isError, false);
  const failed = events.find(event => event.type === 'tool.result' && event.callId === 'b');
  assert.equal(failed.isError, true);
  assert.equal(failed.presentation.card, 'terminal');
  assert.equal('exitCode' in failed.presentation, false); // Pi ACP's synthetic 1 conflicts with the real 7.
  assert.equal(failed.text, '错误\n\nCommand exited with code 7');
  assert.equal(failed.errorText, failed.text);
  assert.equal(failed.presentation.output, failed.text);
  assert.deepEqual(failed.content, [{ type: 'text', text: failed.text }]);
});

test('Pi history keeps raw input and waits for output after the completed tool call', { timeout: 6000 }, async t => {
  const events = await (await open(t, 'pi', 'resume')).history();
  const calls = events.filter(event => event.type === 'tool.call');
  assert.equal(calls.length, 1);
  assert.deepEqual(JSON.parse(calls[0].argsJson), { command: 'ls -l', timeout: 5 });
  assert.equal(calls[0].presentation.command, 'ls -l');
  assert.equal(events.find(event => event.type === 'tool.result').presentation.output, '历史\n');
});

test('Pi rejects mismatched terminals, keeps failure output, caps the UTF-8 tail and drops unstarted calls', { timeout: 6000 }, async t => {
  const session = await open(t);
  const approvals = [];
  const ask = await turn(session, 'approval', approvals);
  assert.equal(ask[0].presentation.command, 'display only');
  assert.equal(approvals.length, 1);
  assert.equal(approvals[0].command, undefined);
  assert.equal(approvals[0].input, undefined);
  const guards = await turn(session, 'guards');
  assert.equal(guards.some(event => event.presentation?.command || event.presentation?.exitCode), false);
  assert.doesNotMatch(JSON.stringify(guards), /secret/);
  const failed = (await turn(session, 'status')).filter(event => event.type === 'tool.result');
  assert.deepEqual(failed.map(event => event.errorText), ['stopped', 'failed', 'failed']);
  assert.equal(failed[0].presentation.signal, 'SIGTERM');
  assert.equal(failed[1].presentation.exitCode, 2);
  assert.equal(failed[2].presentation.exitCode, 1);
  const [bytes, lines] = (await turn(session, 'rolling')).filter(event => event.type === 'tool.result');
  assert.equal(bytes.text, 'b'.repeat(51200) + '\n\n[Showing last 50KB of line 1 (line is 100KB). Full output: /tmp/log]');
  assert.equal(lines.text, 'new\n'.repeat(1999) + 'last');
  const long = await turn(session, 'long');
  for (const event of long.slice(1)) assert.ok(Buffer.byteLength(event.text) <= 65536);
  assert.match(long.at(-1).text, /^…\n.*🧪\n\[Full output: \/tmp\/long\]$/u);
  assert.doesNotMatch(long.at(-1).text, /�/);
  const stop = await turn(session, 'stop');
  assert.deepEqual(stop.map(event => event.type), ['tool.call', 'tool.output', 'tool.result']);
  assert.equal(stop.at(-1).isError, true);
  assert.equal(stop.at(-1).errorText, 'partial output');
});

test('other ACP agents do not promote terminal labels or metadata', { timeout: 6000 }, async t => {
  const events = await turn(await open(t, 'other'), 'live');
  assert.ok(events.some(event => event.type === 'tool.call'));
  assert.equal(events.some(event => event.presentation?.command || event.type === 'tool.output'), false);
  assert.doesNotMatch(JSON.stringify(events), /一行|错误|wrong/);
});
