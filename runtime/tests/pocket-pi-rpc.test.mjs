// Pi RPC is opt-in. Exercise the real process, Hub, queue, catalog and
// transcript paths with an isolated profile, no network, model or account.
import assert from 'node:assert/strict';
import { mkdtempSync, mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { once, EventEmitter } from 'node:events';
import { test } from 'node:test';

const png = 'iVBORw0KGgoAAAANSUhEUgAAAAIAAAADCAYAAAC56t6BAAAAFklEQVR4nGP8z8Dwn4GBgYGJAQrgDAAxOwIE7x6DkQAAAABJRU5ErkJggg==';
const backendId = 'acp:pi';

function frameWriter(output) {
  const frames = [];
  function pump() {
    while (frames.length) {
      const chunk = frames[0].next();
      if (chunk.done) frames.shift();
      else if (!output.write(chunk.value)) {
        // write accepted this chunk. Keep the frame at the head until drain.
        output.once('drain', pump);
        return;
      }
    }
  }
  return chunks => {
    if (frames.push(chunks[Symbol.iterator]()) === 1) pump();
  };
}

test('fake Pi keeps responses behind a frame across repeated drains', () => {
  const output = new EventEmitter();
  const chunks = [];
  output.write = chunk => { chunks.push(chunk); return false; };
  const write = frameWriter(output);
  write(['{"text":"', 'x', '"}\n']);
  write(['{"type":"response"}\n']);
  for (let n = 1; n <= 4; n++) {
    assert.equal(chunks.length, n);
    assert.equal(output.listenerCount('drain'), 1);
    output.emit('drain');
  }
  assert.equal(output.listenerCount('drain'), 0);
  assert.equal(chunks.join(''), '{"text":"x"}\n{"type":"response"}\n');
});

test('fake Pi queues reentrant writes and resumes FIFO after backpressure', () => {
  const output = new EventEmitter();
  const chunks = [];
  const write = frameWriter(output);
  output.write = chunk => {
    chunks.push(chunk);
    if (chunks.length === 1) write(['{"id":1}\n']);
    return chunks.length !== 2;
  };
  write(['{"text":"', 'x', '"}\n']);
  write(['{"id":2}\n']);
  assert.deepEqual(chunks, ['{"text":"', 'x']);
  output.emit('drain');
  assert.equal(output.listenerCount('drain'), 0);
  write(['{"id":3}\n']);
  assert.equal(chunks.join(''), '{"text":"x"}\n{"id":1}\n{"id":2}\n{"id":3}\n');
});

test('fake Pi propagates a write failure on drain before sending queued responses', () => {
  const output = new EventEmitter();
  const failure = new Error('write failed');
  const chunks = [];
  output.write = chunk => {
    chunks.push(chunk);
    if (chunks.length === 2) throw failure;
    return false;
  };
  const write = frameWriter(output);
  write(['{', '}\n']);
  write(['{"type":"response"}\n']);
  assert.throws(() => output.emit('drain'), error => error === failure);
  assert.deepEqual(chunks, ['{', '}\n']);
  assert.equal(output.listenerCount('drain'), 0);
});

// Runs in its own process. The embedded marker may never reach events, model
// choices, diagnostics or errors. No pi-acp executable is needed or started.
function fakePi(frameWriter) {
  const fs = require('node:fs'), path = require('node:path');
  const dir = process.env.PI_CODING_AGENT_DIR;
  if (process.argv.includes('--version')) {
    console.log('1.10.0');
    return;
  }
  if (process.argv.slice(2, 5).join(' ') !== '--mode rpc --no-themes') process.exit(3);
  fs.appendFileSync(path.join(dir, 'opened'), 'open\n');
  const mode = process.env.PI_TEST_MODE;
  fs.writeFileSync(path.join(dir, 'pid'), String(process.pid));
  if (mode === 'startup') process.exit(1);
  if (mode === 'idle') setInterval(() => {
    if (fs.existsSync(path.join(dir, 'stop'))) process.exit(1);
  }, 20).unref();
  const resume = process.argv.indexOf('--session');
  let sessionFile = resume === -1 ? path.join(dir, 'sessions', '--project--', 'pi-local.jsonl') : process.argv[resume + 1];
  let sessionId = mode === 'sibling' ? 'pi-sibling' : 'pi-local';
  if (mode === 'sibling') sessionFile = path.join(dir, 'sibling.jsonl');
  const a = { provider: 'sample', id: 'a', name: 'A', apiKey: 'PRIVATE_MARKER' };
  const b = { provider: 'sample', id: 'path/b', name: 'B' };
  let model = a, thinkingLevel = 'high', sessionName;
  process.stdout.on('error', error => {
    if (error.code === 'EPIPE') process.exit(0);
    throw error;
  });
  const write = frameWriter(process.stdout);
  const say = data => write([JSON.stringify(data) + '\n']);
  const send = (type, data) => say({ type, ...data });
  const selected = message => send('message_end', { message });
  const secret = { role: 'system', content: 'PRIVATE_MARKER' };
  const messages = resume === -1 ? [] : fs.readFileSync(sessionFile, 'utf8').trim().split('\n').slice(1)
    .map(line => JSON.parse(line).message).filter(Boolean);
  const save = () => {
    fs.mkdirSync(path.dirname(sessionFile), { recursive: true });
    const entries = [{ type: 'session', version: 3, id: sessionId, cwd: process.cwd(), timestamp: new Date().toISOString() },
      { type: 'model_change', provider: model.provider, modelId: model.id },
      ...messages.map(message => ({ type: 'message', message })), { type: 'session_info', name: sessionName }];
    fs.writeFileSync(sessionFile, entries.map(row => JSON.stringify(row)).join('\n') + '\n');
  };
  const done = (text = 'done') => {
    const message = { role: 'assistant', stopReason: 'stop', model: model.id, provider: model.provider, content: [{ type: 'text', text }] };
    selected(message);
    messages.push(message);
    save();
    send('turn_end'); send('agent_end', { willRetry: false }); send('agent_settled', { aborted: false });
  };
  require('node:readline').createInterface({ input: process.stdin }).on('line', line => {
    const request = JSON.parse(line);
    const { type: command, id } = request;
    const ok = data => send('response', { id, command, success: true, data });
    const fail = error => send('response', { id, command, success: false, error });
    if (command === mode) return fail('Unknown command: PRIVATE_MARKER');
    switch (command) {
      case 'get_state':
        if (fs.existsSync(path.join(dir, 'switched'))) sessionId = 'other-id';
        return ok({ sessionId: process.env.PI_TEST_MISMATCH ? 'other-id' : sessionId, sessionFile, sessionName, model, thinkingLevel });
      case 'get_available_thinking_levels': return ok({ levels: model === a ? ['off', 'high'] : ['off'] });
      case 'get_available_models': return ok({ models: [a, b] });
      case 'set_model':
        if (request.provider !== b.provider || request.modelId !== b.id) return fail('Model not found');
        model = b;
        thinkingLevel = 'off';
        return ok(model);
      case 'set_session_name': sessionName = request.name; save(); return ok();
      case 'get_messages':
        if (mode === 'switch-history') sessionId = 'other-id';
        return ok({ messages: [secret, ...messages] });
      case 'get_commands': return ok({ commands: [{ name: 'extension', description: 'Choices', sourceInfo: secret }] });
      case 'get_session_stats': return ok({ contextUsage: { tokens: 99, contextWindow: 8192 } });
      case 'compact': return fail('Nothing to compact (session too small)');
      case 'abort':
        if (global.release) {
          ok();
          send('agent_settled', { aborted: true });
          return;
        }
        if (global.pending) {
          global.abort = ok;
          return;
        }
        send('agent_settled', { aborted: true });
        return ok();
      case 'extension_ui_response':
        if (request.cancelled && id === 'hook') {
          return send('extension_ui_request', { id: 'again', method: 'input', title: 'Again' });
        }
        if (request.cancelled && id === 'again') {
          fs.writeFileSync(path.join(dir, 'declined'), 'yes');
          return setTimeout(global.release, 25);
        }
        if (request.cancelled && id === 'early') return send('extension_ui_request', { id: 'late', method: 'confirm', title: 'Second question' });
        if (request.cancelled && id === 'late') {
          global.pending = false;
          send('agent_settled', { aborted: true });
          return global.abort();
        }
        if (request.cancelled) return;
        if (id === 'choose') return send('extension_ui_request', { id: 'confirm', method: 'confirm', title: request.value, message: 'Confirm?' });
        if (id === 'confirm') return done(request.confirmed ? 'yes' : 'no');
        return done(request.value);
      case 'prompt': {
        const { message, images } = request;
        fs.appendFileSync(path.join(dir, 'prompts'), 'p');
        if (message.startsWith('hook-')) {
          global.release = () => ok({ disposition: message.slice(5) });
          return send('extension_ui_request', { id: 'hook', method: 'input', title: 'Before prompt' });
        }
        if (message === 'missing') return ok({});
        if (message === 'unknown') return ok({ disposition: 'PRIVATE_MARKER' });
        if (message === 'fail-fast') return fail('400: {"error":{"param":"secret_PRIVATE_MARKER"}}');
        ok({ disposition: message === '/extension' ? 'handled' : 'started' });
        if (message === '/extension') return;
        send('agent_start'); send('turn_start');
        const user = { role: 'user', content: [{ type: 'text', text: message }, ...(images ?? [])] };
        selected(user);
        messages.push(user);
        if (message === 'exit') return process.exit(1);
        if (message === 'switch') {
          sessionId = 'other-id';
          sessionFile = path.join(dir, 'other.jsonl');
          return done('PRIVATE_MARKER');
        }
        if (message === 'large') {
          // One oversized JSONL frame, with bounded producer memory.
          function* largeFrame() {
            yield '{"type":"message_update","text":"PRIVATE_MARKER';
            const block = 'x'.repeat(65536);
            for (let i = 0; i < 528; i++) yield block;
            yield '"}\n';
          }
          return write(largeFrame());
        }
        if (message === 'hold') return send('extension_ui_request', { method: 'notify', id: 'running', message: 'Holding' });
        if (message === 'stop-questions') {
          global.pending = true;
          return send('extension_ui_request', { id: 'early', method: 'confirm', title: 'Before start' });
        }
        if (message === 'question') return send('extension_ui_request', { id: 'choose', method: 'select', title: 'Color?', options: ['Gold', 'Blue'] });
        if (message === 'write') return send('extension_ui_request', { id: 'editor', method: 'editor', title: 'Type', prefill: 'A' });
        if (message === 'bad') {
          const result = { role: 'assistant', stopReason: 'error',
            errorMessage: '400: {"message":"PRIVATE_MARKER","param":"reasoning_effort"}', content: [] };
          selected(result);
          messages.push(result);
          save();
          return send('agent_settled', { aborted: false });
        }
        if (message === 'bash') {
          const args = { command: "printf 'line\\nline\n'; exit 7" };
          const ref = { toolName: 'bash', toolCallId: 'reused-id' };
          const call = { role: 'assistant', stopReason: 'toolUse', content: [{ type: 'toolCall', name: 'bash', arguments: args, id: ref.toolCallId }] };
          messages.push(call);
          selected(call);
          send('tool_execution_start', { ...ref, args });
          for (const text of ['line\n', 'line\nline\n']) send('tool_execution_update', { ...ref, partialResult: { content: [{ type: 'text', text }] } });
          const result = { ...ref, role: 'toolResult', content: [{ type: 'text', text: 'line\nline\n\n\nCommand exited with code 7' }], isError: true };
          send('tool_execution_end', { ...ref, isError: true, result: { ...result, structuredContent: { output: 'line\nline\n', exit_code: 7 } } });
          selected(result);
          messages.push(result);
          send('turn_end');
          send('agent_end', { willRetry: true });
          send('turn_start');
        }
        send('message_update', { assistantMessageEvent: { type: 'text_delta', contentIndex: 0, delta: 'OK\u2028' } });
        done('OK\u2028done');
        break;
      }
      default: fail('Unknown command: ' + command);
    }
  });
}

async function profile(t, path, kind = 'rpc') {
  const dir = mkdtempSync(join(tmpdir(), 'pocket pi rpc '));
  const exe = join(dir, 'pi.cjs');
  const dataRoot = join(dir, 'host');
  const project = join(dir, 'work');
  mkdirSync(project);
  writeFileSync(exe, '#!/usr/bin/env node\n(' + fakePi.toString() + ')(' + frameWriter.toString() + ');\n', { mode: 0o700 });
  const previous = new Map();
  const env = {
    HOME: dir, USERPROFILE: dir, PI_CODING_AGENT_DIR: dir, PI_CODING_AGENT_SESSION_DIR: undefined,
    PI_ACP_PI_COMMAND: exe, PI_TEST_MISMATCH: undefined, PI_TEST_MODE: undefined,
  };
  for (const [name, value] of Object.entries(env)) {
    previous.set(name, process.env[name]);
    if (value === undefined) delete process.env[name]; else process.env[name] = value;
  }
  const hubs = [];
  t.after(async () => {
    try { for (const hub of hubs) await hub.dispose(); }
    finally {
      for (const [name, value] of previous) {
        if (value === undefined) delete process.env[name]; else process.env[name] = value;
      }
      rmSync(dir, { recursive: true, force: true });
    }
  });
  const { AgentHub } = await import(new URL(path + 'hub.js', import.meta.url));
  const boot = () => {
    const hub = new AgentHub({ dataRoot });
    hubs.push(hub);
    return hub;
  };
  const first = boot();
  await first.settings({ piTransport: kind });
  await first.dispose();
  return { hub: boot(), dir, project, dataRoot };
}

async function visit({ hub, project }, sessionId) {
  const target = sessionId ? { kind: 'resume', cwd: project, sessionId } : { kind: 'create', cwd: project };
  const key = await hub.start({ backendId, target, locale: 'en' });
  const changes = new EventEmitter();
  const events = [];
  const sub = hub.attach(key, update => { events.push(...(update.events ?? [])); changes.emit('event'); });
  events.push(...sub.events);
  const wait = async condition => {
    const signal = AbortSignal.timeout(8000);
    while (!condition()) await once(changes, 'event', { signal });
  };
  let n = 0;
  const send = (text, images, id, placement = 'turn') => hub.submit(key,
    { text, clientMessageId: id ?? 'user-' + (++n), ...(images ? { images } : {}) }, placement, sub.instanceId);
  const run = async (text, images) => {
    const start = events.length;
    assert.equal((await send(text, images)).accepted, true);
    await wait(() => events.slice(start).some(event => event.type === 'turn.end'));
    return events.slice(start);
  };
  return { key, sub, events, send, run, wait, async close() { sub.detach(); await hub.close(key); } };
}

for (const [host, path] of [['standalone', '../agent-host/lib/agents/'], ['bridge', '../bridge/dsh-go-bridge/lib/agents/']]) {
  const spec = (name, fn) => test(host + ' Pi RPC: ' + name, { timeout: 30000 }, fn);

  async function reaped(f, prompts) {
    const pid = Number(readFileSync(join(f.dir, 'pid'), 'utf8'));
    assert.ok(pid > 0);
    for (let n = 0; ; n++) {
      try { process.kill(pid, 0); }
      catch (error) {
        assert.equal(error.code, 'ESRCH');
        break;
      }
      assert.ok(n < 200, 'Pi child still running');
      await new Promise(resolve => setTimeout(resolve, 20));
    }
    assert.equal(f.hub.liveSessions().length, 0);
    assert.equal(readFileSync(join(f.dir, 'opened'), 'utf8'), 'open\n');
    assert.equal(readdirSync(f.dir).includes('prompts') ? readFileSync(join(f.dir, 'prompts'), 'utf8') : '', 'p'.repeat(prompts));
  }

  async function disposed(f, live, code, prompts = 1) {
    const status = () => live.events.find(e => e.type === 'session.status' && e.status === 'disposed');
    await live.wait(status);
    assert.equal(status().error.code, code);
    const ends = live.events.filter(e => e.type === 'turn.end');
    if (prompts) {
      assert.equal(ends.length, prompts);
      assert.equal(ends.at(-1).reason.kind, 'error');
      assert.equal(ends.at(-1).reason.code, code);
    } else assert.equal(ends.length, 0);
    assert.doesNotMatch(JSON.stringify(live.events), /PRIVATE_MARKER/);
    await assert.rejects(async () => live.send('retry'), { code: 'not-live' });
    await reaped(f, prompts);
  }

  for (const disposition of ['started', 'queued']) spec('late ' + disposition + ' after input hook abort', async t => {
    const f = await profile(t, path);
    const live = await visit(f);
    await live.send('hook-' + disposition);
    const questions = () => live.events.filter(e => e.type === 'question.request');
    await live.wait(() => questions().length);
    const view = await f.hub.view(live.key);
    const receipt = await f.hub.cancel(live.key, 'user', { instanceId: view.instanceId, turnToken: view.activeTurn.turnToken });
    assert.equal(receipt.outcome, 'unknown');
    assert.equal(receipt.error.code, 'cancel-result-unknown');
    assert.equal(questions().length, 1);
    assert.equal(readFileSync(join(f.dir, 'declined'), 'utf8'), 'yes');
    await disposed(f, live, 'cancel-result-unknown');
  });

  spec('an extension changing session cannot publish another transcript', async t => {
    const f = await profile(t, path);
    const live = await visit(f);
    await live.run('original');
    const file = join(f.dir, 'sessions', '--project--', 'pi-local.jsonl');
    const before = readFileSync(file);
    await live.send('switch');
    await disposed(f, live, 'session-changed', 2);
    assert.deepEqual(readFileSync(file), before);
    assert.match(readFileSync(join(f.dir, 'other.jsonl'), 'utf8'), /other-id/);
  });

  spec('identity changes fence rename and history replay', async t => {
    const f = await profile(t, path);
    const live = await visit(f);
    await live.run('original');
    const file = join(f.dir, 'sessions', '--project--', 'pi-local.jsonl');
    const before = readFileSync(file);
    writeFileSync(join(f.dir, 'switched'), '');
    await assert.rejects(f.hub.rename(live.key, 'wrong', live.sub.instanceId), { code: 'session-changed' });
    await live.wait(() => live.events.some(e => e.status === 'disposed'));
    await reaped(f, 1);
    rmSync(join(f.dir, 'switched'));
    process.env.PI_TEST_MODE = 'switch-history';
    await assert.rejects(visit(f, 'pi-local'), { code: 'session-changed' });
    assert.equal(f.hub.liveSessions().length, 0);
    assert.deepEqual(readFileSync(file), before);
  });

  for (const mode of ['startup', 'get_available_thinking_levels', 'get_commands']) spec('startup fails closed for ' + mode, async t => {
    const f = await profile(t, path);
    process.env.PI_TEST_MODE = mode;
    await assert.rejects(visit(f), { code: mode === 'startup' ? 'pi-rpc-disconnected' : 'pi-rpc-version' });
    await reaped(f, 0);
  });

  spec('a disconnected process leaves a second live conversation usable', async t => {
    const f = await profile(t, path);
    const first = await visit(f);
    process.env.PI_TEST_MODE = 'sibling';
    const second = await visit(f);
    assert.notEqual(first.key, second.key);
    await first.send('exit');
    await first.wait(() => first.events.some(e => e.status === 'disposed'));
    assert.equal(f.hub.liveSessions().length, 1);
    const events = await second.run('still here');
    assert.equal(events.find(e => e.type === 'turn.end').reason.kind, 'completed');
    await second.close();
  });

  spec('idle disconnect retires the live visit', async t => {
    const f = await profile(t, path);
    process.env.PI_TEST_MODE = 'idle';
    const live = await visit(f);
    writeFileSync(join(f.dir, 'stop'), '');
    await disposed(f, live, 'pi-rpc-disconnected', 0);
  });

  for (const [command, code] of [['exit', 'pi-rpc-disconnected'], ['large', 'pi-rpc-too-large'],
    ['missing', 'pi-rpc-version'], ['unknown', 'pi-rpc-version']]) spec('fatal prompt ' + command, async t => {
    const f = await profile(t, path);
    const live = await visit(f);
    await live.send(command);
    await disposed(f, live, code);
  });

  spec('first list after restart needs no adapter, browsing opens no conversation and a live visit keeps its transport', async t => {
    const f = await profile(t, path);
    const { hub, dir, project } = f;
    const row = (await hub.list({ only: [backendId] })).find(row => row.id === backendId);
    assert.equal(row.piTransport, 'rpc');
    assert.equal(row.installed, true);
    assert.equal(row.canDelete, false);
    assert.deepEqual(await hub.sessions(backendId, { cwd: project }), []);
    assert.ok(!readdirSync(dir).includes('opened'));
    const live = await visit(f);
    const caps = await hub.capabilities(live.key);
    assert.equal(caps.models.current, 'sample/a');
    assert.equal(caps.permissions, false);
    assert.equal(caps.questions, true);
    assert.ok(caps.commands.some(option => option.name === 'extension'));
    assert.doesNotMatch(JSON.stringify(caps), /PRIVATE_MARKER/);
    assert.equal((await hub.setModel(live.key, 'sample/path/b')).kind, 'switched');
    const after = await hub.capabilities(live.key);
    assert.equal(after.models.current, 'sample/path/b');
    assert.deepEqual(after.effort.levels.map(row => row.id), ['off']);
    await assert.rejects(hub.setEffort(live.key, 'high'), { code: 'effort-unavailable' });
    await live.run('hello');
    await hub.rename(live.key, 'Testing', live.sub.instanceId);
    const saved = await hub.sessions(backendId, {});
    assert.deepEqual(saved.map(item => item.title), ['Testing']);
    await hub.settings({ piTransport: 'acp' });
    assert.equal(await hub.start({ backendId, target: { kind: 'resume', sessionId: 'pi-local', cwd: project } }), live.key);
    assert.equal((await live.run('next')).filter(e => e.type === 'turn.end').length, 1);
    assert.equal(readFileSync(join(dir, 'opened'), 'utf8'), 'open\n');
    await live.close();
  });

  spec('one real command row per invocation, one terminal tail, two images after reopening, no private context', async t => {
    const f = await profile(t, path);
    const live = await visit(f);
    const images = [{ base64: png, mediaType: 'image/png' }];
    const first = await live.run('bash', images);
    assert.equal(first.filter(e => e.type === 'tool.output').map(e => e.text).join(''), 'line\nline\n');
    assert.equal(first.find(e => e.type === 'assistant.delta').delta.text, 'OK\u2028');
    await live.run('bash');
    await live.run('', images);
    await live.close();
    const saved = await visit(f, 'pi-local');
    for (const { events } of [live, saved]) {
      const calls = events.filter(e => e.type === 'tool.call');
      assert.equal(calls.length, 2);
      assert.notEqual(calls[0].callId, calls[1].callId);
      assert.match(calls[0].presentation.command, /exit 7/);
      const results = events.filter(e => e.type === 'tool.result');
      assert.equal(results.length, 2);
      assert.equal(results[0].presentation.exitCode, 7);
      assert.equal(results[0].presentation.output, 'line\nline\n');
      assert.ok(results[0].isError);
      const inputs = events.filter(e => e.type === 'user.message');
      assert.deepEqual(inputs.map(e => [e.text, e.images?.[0]?.width]), [['bash', 2], ['bash', undefined], ['', 2]]);
      assert.doesNotMatch(JSON.stringify(events), /PRIVATE_MARKER|iVBORw0KGgo/);
    }
    await saved.close();
  });

  spec('select, confirm and editor use the actual question id and never allow a session grant', async t => {
    const f = await profile(t, path);
    const { key, send, wait, events } = await visit(f);
    const questions = () => events.filter(e => e.type === 'question.request').map(e => e.request);
    assert.ok((await send('question')).accepted);
    await wait(() => questions().length === 1);
    const one = questions()[0];
    assert.equal(one.questions[0].hideCustomInput, true);
    const answer = (id, reply) => f.hub.answerQuestion(key, id, { answers: [reply] });
    assert.throws(() => answer(one.requestId, { selected: ['Unknown'] }), { code: 'bad-request' });
    answer(one.requestId, { selected: ['Blue'] });
    await wait(() => questions().length === 2);
    const two = questions()[1];
    assert.equal(two.questions[0].question, 'Blue');
    assert.equal(two.questions[0].detail, 'Confirm?');
    assert.throws(() => answer(one.requestId, { selected: ['Gold'] }), { code: 'question-gone' });
    await f.hub.answerAsk(key, two.requestId, { option: '1' });
    await wait(() => events.some(e => e.type === 'turn.end'));
    assert.equal(events.find(e => e.type === 'assistant.message').blocks[0].text, 'no');
    await send('write');
    await wait(() => questions().length === 3);
    answer(questions()[2].requestId, { selected: [], custom: 'Revised' });
    await wait(() => events.filter(e => e.type === 'turn.end').length === 2);
    assert.equal(events.filter(e => e.type === 'question.settled').length, 3);
    assert.equal(events.filter(e => e.type === 'assistant.message').at(-1).blocks[0].text, 'Revised');
    await send('stop-questions');
    await wait(() => questions().length === 4);
    const view = await f.hub.view(key);
    const receipt = await f.hub.cancel(key, 'user', { instanceId: view.instanceId, turnToken: view.activeTurn.turnToken });
    assert.equal(receipt.outcome, 'confirmed');
    assert.equal((await f.hub.view(key)).status, 'idle');
    assert.equal(questions().length, 4);
    assert.ok(!events.some(e => e.type === 'permission.request'));
  });

  spec('a 400 keeps only a public parameter, local commands settle, Stop releases exactly one turn and respects withdrawal', async t => {
    const f = await profile(t, path);
    const live = await visit(f);
    const end = list => list.find(e => e.type === 'turn.end').reason;
    const failure = end(await live.run('bad'));
    assert.match(failure.message, /400.*reasoning_effort/);
    assert.equal(failure.kind, 'error');
    assert.equal(end(await live.run('fail-fast')).kind, 'error');
    assert.equal(end(await live.run('/extension')).kind, 'completed');
    const compact = await live.run('/compact');
    assert.ok(compact.some(e => e.type === 'notice' && /Nothing to compact/.test(e.text)));
    assert.equal(end(compact).kind, 'completed');
    assert.doesNotMatch(JSON.stringify(live.events), /PRIVATE_MARKER/);
    assert.equal((await live.send('hold')).accepted, true);
    await live.wait(() => live.events.some(e => e.type === 'notice' && e.text === 'Holding'));
    const instanceId = live.sub.instanceId;
    const target = { instanceId, turnToken: (await f.hub.view(live.key)).activeTurn.turnToken };
    assert.equal((await live.send('withdraw', undefined, 'queued', 'followup')).queued, true);
    assert.equal(f.hub.withdrawQueued(live.key, instanceId, 'queued').state, 'withdrawn');
    assert.equal((await live.send('resume', undefined, 'after', 'followup')).queued, true);
    const receipt = await f.hub.cancel(live.key, 'user', target);
    assert.equal(receipt.outcome, 'confirmed');
    await live.wait(() => live.events.filter(e => e.type === 'turn.end').length >= 6);
    const delivered = live.events.filter(e => e.type === 'user.message');
    assert.equal(delivered.filter(e => e.text === 'resume').length, 1);
    assert.equal(delivered.filter(e => e.text === 'withdraw').length, 0);
    assert.equal(live.events.filter(e => e.type === 'turn.end' && e.reason.kind === 'aborted').length, 1);
    assert.equal((await f.hub.view(live.key)).status, 'idle');
  });

  spec('empty, replaced and ambiguous files cannot silently open a new or unrelated session', async t => {
    const f = await profile(t, path);
    const { dir, project, hub } = f;
    const live = await visit(f);
    await live.run('test');
    await live.close();
    const base = join(dir, 'sessions', '--project--');
    const file = join(base, 'pi-local.jsonl');
    const real = readFileSync(file);
    const refused = () => assert.rejects(visit(f, 'pi-local'), { code: 'session-changed' });
    writeFileSync(file, '');
    await refused();
    assert.equal(readFileSync(file).length, 0);
    writeFileSync(file, JSON.stringify({ type: 'session', cwd: project, id: 'pi-other' }));
    await refused();
    writeFileSync(file, real);
    await assert.rejects(visit({ ...f, project: dir }, 'pi-local'), { code: 'session-changed' });
    const second = join(base, 'other.jsonl');
    writeFileSync(second, real);
    await refused();
    assert.deepEqual(await hub.sessions(backendId, {}), []);
    rmSync(second);
    assert.equal(readFileSync(join(dir, 'opened'), 'utf8'), 'open\n');
    process.env.PI_TEST_MISMATCH = '1';
    await refused();
    assert.equal(hub.liveSessions().length, 0);
    assert.deepEqual(readFileSync(file), real);

    // ACP's map must also be checked before it gets to launch the adapter.
    await hub.settings({ piTransport: 'acp' });
    const index = join(dir, '.pi', 'pi-acp');
    mkdirSync(index, { recursive: true });
    const entry = sessionFile => writeFileSync(join(index, 'session-map.json'), JSON.stringify({
      version: 1, sessions: { 'pi-local': { sessionId: 'pi-local', cwd: project, sessionFile } },
    }));
    for (const content of [null, '', JSON.stringify({ type: 'session', cwd: project, id: 'pi-other' })]) {
      if (content !== null) writeFileSync(second, content);
      entry(second);
      await refused();
    }
    const external = join(dir, 'outside.jsonl');
    writeFileSync(external, real);
    entry(external);
    await refused();
    assert.deepEqual(readFileSync(external), real);
  });
}
