// Exercise both shipped Codex adapters with their RPC transport replaced. No
// CLI, home directory, account, provider connection or real token is involved.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { patchCodexFork } from '../lib/pocket-codex-fork.mjs';

const target = { kind: 'resume', sessionId: 'source' };
const cwd = process.cwd();
const selected = 'dshtui-second';
const profile = { id: 'second', name: '第二个渠道', baseUrl: 'http://127.0.0.1:9998/v1', tokenRef: 'sample' };
const source = { id: target.sessionId, modelProvider: 'dshtui-first', status: { type: 'notLoaded' }, cwd };
const reply = () => ({
  cwd, modelProvider: selected,
  thread: { id: 'copy', cwd, forkedFromId: 'source', modelProvider: selected, ephemeral: false }
});

function sandbox(vendor, t) {
  const calls = [];
  const control = {
    current: { ...profile, models: { shortcut: 'model-b' } }, source: { ...source }, answer: reply(),
    native: false, closes: 0, key: 'test-credential', resumeError: undefined, daemon: undefined
  };
  const host = {
    cwd, locale: () => 'en', sandboxAvailable: true, debug() {},
    tokenStore: { read: () => control.key },
    codexLaunch: { project_doc_max_bytes: 65536, tool_output_token_limit: 2048 },
    mcpServers: [{ name: 'demo', command: 'server', args: [] }]
  };
  const options = {
    executable: { path: 'not-a-real-executable', version: '0.179.0' },
    env: { CODEX_HOME: cwd },
    prefs: { read: () => ({ model: 'shortcut', mode: 'read-only', effort: 'high' }) },
    channels: { read: () => control.native ? { channels: [] } : { channels: [control.current], active: control.current.id } },
    hubDeps: {
      idleMs: 20,
      transportFactory({ onLine, args }) {
        const proxy = args[1] === 'proxy';
        return {
          close() { control.closes++; },
          write(line) {
            const recorded = proxy ? control.daemon : control.source;
            const { method, id, params } = JSON.parse(line);
            calls.push({ method, params, proxy });
            if (id === undefined) return true;
            let result = {}, error;
            switch (method) {
              case 'initialize': result = { userAgent: 'codex-cli/0.179.0', codexHome: cwd }; break;
              case 'thread/read': result = { thread: recorded }; error = control.readError; break;
              case 'thread/loaded/list': result = { data: [target.sessionId] }; break;
              case 'config/read':
                result = { config: {
                  model_provider: control.native ? 'openai' : 'dshtui-' + control.current.id,
                  model_providers: { 'dshtui-first': { base_url: 'http://127.0.0.1:9997/v1' } }
                } };
                break;
              case 'thread/start':
                result = { thread: { id: 'fresh', cwd, turns: [] }, model: 'shortcut', modelProvider: selected, cwd };
                break;
              case 'turn/start': {
                const n = calls.filter(call => call.method === method).length;
                const turnId = 't-' + n, session = { threadId: 'fresh' };
                const notify = (method, part) => onLine(JSON.stringify({ method, params: { ...session, ...part } }));
                const user = { type: 'userMessage', id: 'u-' + n, clientId: params.clientUserMessageId, content: params.input };
                const assistant = { type: 'agentMessage', id: 'r-' + n, text: 'answer ' + n };
                const started = { id: turnId, status: 'inProgress', items: [] };
                const done = { id: turnId, status: 'completed', items: [user, assistant] };
                queueMicrotask(() => {
                  if (n === 2) onLine(JSON.stringify({ id, result: { turn: started } }));
                  notify('turn/started', { turn: started });
                  notify('thread/tokenUsage/updated', { turnId, tokenUsage: {
                    last: { totalTokens: n * 9000 }, ...(n === 2 ? { modelContextWindow: 333333 } : {}),
                  } });
                  notify('item/started', { turnId, item: user });
                  notify('item/completed', { turnId, item: user });
                  notify('item/started', { turnId, item: { ...assistant, text: '' } });
                  notify('item/completed', { turnId, item: assistant });
                  notify('turn/completed', { turn: done });
                  if (n === 1) onLine(JSON.stringify({ id, result: { turn: started } }));
                });
                return true;
              }
              case 'thread/resume':
                error = control.resumeError;
                result = control.resumeReply ?? { thread: recorded, modelProvider: recorded.modelProvider };
                break;
              case 'thread/fork': result = control.answer; error = control.forkError; break;
              case 'thread/unsubscribe': error = control.unsubscribeError; break;
            }
            queueMicrotask(() => onLine(JSON.stringify({ id, ...(error ? { error } : { result }) })));
            return true;
          }
        };
      }
    }
  };
  const methods = name => calls.filter(call => call.method === name);
  const open = (request = target) => vendor.codexBackend.open(request, host, options);
  const offer = async (request = target) => {
    try { await open(request); }
    catch (error) {
      assert.equal(error.code, 'codex-provider-mismatch', error.message);
      return error;
    }
    assert.fail('A provider change should require confirmation');
  };
  const fork = (proposal, request = target) => vendor.codexBackend.forkForCurrentProvider(
    request, host, proposal.expectedProvider, proposal.providerFingerprint, options
  );
  t.after(async () => {
    await vendor.closeAllCodexHubs();
    assert.equal(methods('thread/start').length, control.creating ? 1 : 0);
    assert.equal(methods('turn/start').length, control.creating ? 2 : 0);
  });
  return { calls, control, methods, open, offer, fork };
}

test('the fork patch refuses drift and accidental re-application', () => {
  assert.throws(() => patchCodexFork(''), /Review Pocket Codex fork/);
  const generator = readFileSync(new URL('../lib/vendor-agent-backends.mjs', import.meta.url), 'utf8');
  assert.match(generator, /patchCodexFork\(patchCodexLaunch\(/);
});

for (const dir of ['agent-host', 'bridge/dsh-go-bridge']) {
  const base = new URL('../' + dir + '/lib/vendor/agent-backends/', import.meta.url);
  const name = 'agent-backends.mjs';
  const vendor = await import(new URL(name, base));
  test(dir + ' new chat accepts its first two prompts, even when the first turn finishes before the RPC returns', async t => {
    const { open, methods, control } = sandbox(vendor, t);
    control.creating = true;
    const chat = await open({ kind: 'create', cwd });
    const events = [];
    chat.subscribe(batch => events.push(...batch));
    const of = type => events.filter(e => e.type === type);
    try {
      assert.equal('model_context_window' in methods('thread/start')[0].params.config, false);
      for (let n = 1; n <= 2; ++n) {
        const id = 'cold-' + n;
        const result = await chat.submit({ text: 'first ' + n, clientMessageId: id }, 'turn');
        assert.equal(result.accepted, true);
        await new Promise(resolve => setImmediate(resolve));
        assert.equal(of('user.message').at(-1).id, id);
        assert.equal(of('assistant.message').at(-1).blocks[0].text, 'answer ' + n);
        assert.equal(of('user.message').length, n);
        assert.equal(of('turn.start').length, n);
        assert.equal(of('turn.end').length, n);
        const usage = of('context.usage').at(-1);
        assert.equal(usage.used, n * 9000);
        assert.equal(usage.max, n === 2 ? 333333 : undefined);
        assert.equal(of('context.capacity').at(-1)?.contextWindow, usage.max);
        assert.equal(of('turn.end').at(-1).reason.kind, 'completed');
        assert.equal(chat.status, 'idle');
      }
      assert.deepEqual(methods('turn/start').map(c => c.params.clientUserMessageId), ['cold-1', 'cold-2']);
    } finally {
      await chat.dispose();
    }
  });

  test(dir + ' ships a pinned fork implementation', () => {
    const bundle = readFileSync(new URL(name, base));
    const manifest = JSON.parse(readFileSync(new URL('manifest.json', base)));
    assert.equal(manifest.files[name].sha256, createHash('sha256').update(bundle).digest('hex'));
    assert.equal(manifest.files[name].bytes, bundle.length);
    assert.ok(manifest.patches.includes('pocket-codex-fork'));
    assert.throws(() => patchCodexFork(bundle.toString()), /Review Pocket Codex fork/);
  });

  test(dir + ' refuses an implicit provider switch even with cwd and both providers configured', async t => {
    const { methods, offer, control } = sandbox(vendor, t);
    const proposal = await offer({ ...target, cwd });
    assert.equal(proposal.providerLabel, profile.name);
    assert.equal(proposal.expectedProvider, selected);
    assert.match(proposal.providerFingerprint, /^[a-f0-9]{64}$/);
    assert.deepEqual(JSON.parse(JSON.stringify(proposal)), { code: 'codex-provider-mismatch' });
    assert.doesNotMatch(proposal.message, /127\.0\.0\.1|test-credential|dshtui-/);
    assert.deepEqual(methods('thread/read')[0].params, { threadId: 'source', includeTurns: false });
    for (const name of ['http://private.example/', 'sk-test', 'Token sample', 'A'.repeat(80)]) {
      control.current.name = name;
      assert.equal((await offer()).providerLabel, 'Codex');
    }
    assert.equal(methods('thread/resume').length, 0);
    assert.equal(methods('thread/fork').length, 0);
  });

  test(dir + ' confirms exactly one separate fork, validates its parent, releases and returns recorded cwd', async t => {
    const { methods, offer, fork, control } = sandbox(vendor, t);
    const proposal = await offer();
    assert.deepEqual(await fork(proposal), { sessionId: 'copy', cwd });
    assert.equal(methods('thread/fork').length, 1);
    const { params } = methods('thread/fork')[0];
    assert.equal(params.model, 'model-b');
    assert.equal(params.modelProvider, selected);
    assert.equal(params.cwd, cwd);
    assert.equal(params.threadId, target.sessionId);
    assert.equal(params.excludeTurns, true);
    assert.equal(params.ephemeral, false);
    assert.equal('model_context_window' in params.config, false);
    assert.equal(params.config.project_doc_max_bytes, 65536);
    assert.equal(params.config.tool_output_token_limit, 2048);
    assert.equal(params.config.model_reasoning_effort, 'high');
    assert.equal(params.config['mcp_servers.demo.command'], 'server');
    assert.equal(methods('thread/resume').length, 0);
    assert.deepEqual(methods('thread/unsubscribe').map(c => c.params.threadId), ['copy']);
    await new Promise(resolve => setTimeout(resolve, 60));
    assert.equal(control.closes, 1);
  });

  test(dir + ' rejects a stale confirmation, changed source, or changed deployment before issuing a fork', async t => {
    const { methods, offer, fork, control } = sandbox(vendor, t);
    const proposal = await offer();
    await assert.rejects(fork({}), /Invalid Codex/);
    await assert.rejects(fork(proposal, { kind: 'create', cwd }), /Invalid Codex/);
    await assert.rejects(fork(proposal, { ...target, cwd: cwd + '-other' }), /changed/);
    for (const change of [{ id: 'wrong' }, { modelProvider: selected }, { modelProvider: '' },
        { cwd: '' }, { status: { type: 'active' } }, { ephemeral: true }]) {
      control.source = { ...source, ...change };
      await assert.rejects(fork(proposal), /changed/);
    }
    control.source = { ...source };
    control.current.baseUrl += '/new';
    await assert.rejects(fork(proposal), /changed/);
    control.current.id = 'third';
    await assert.rejects(fork(proposal), /changed/);
    assert.equal(methods('thread/fork').length, 0);
  });

  test(dir + ' rejects invalid fork results and never unsubscribes the source', async t => {
    const { methods, offer, fork, control } = sandbox(vendor, t);
    const proposal = await offer();
    for (const invalid of [{ id: 'source' }, { id: '' }, { id: 'a/b' }, { forkedFromId: 'foreign' },
        { modelProvider: 'first' }, { cwd: 'other' }, { ephemeral: true }]) {
      control.answer = reply();
      Object.assign(control.answer.thread, invalid);
      await assert.rejects(fork(proposal), /Codex fork/);
    }
    control.answer = { ...reply(), modelProvider: 'first' };
    await assert.rejects(fork(proposal), /Codex fork/);
    assert.deepEqual(methods('thread/unsubscribe').map(c => c.params.threadId), Array(5).fill('copy'));
    control.forkError = { code: -32600, message: 'fork refused' };
    await assert.rejects(fork(proposal), /fork refused/);
    assert.equal(methods('thread/unsubscribe').length, 5);
  });

  test(dir + ' read errors, stale identities and missing metadata cannot silently resume or offer migration', async t => {
    const { methods, control, open } = sandbox(vendor, t);
    control.readError = { code: -32603, message: 'read transport unavailable' };
    await assert.rejects(open({ ...target, cwd }), /read transport unavailable/);
    control.readError = undefined;
    control.source.id = 'another-thread';
    await assert.rejects(open(), /Cannot verify the original/);
    control.source = { ...source, modelProvider: '' };
    await assert.rejects(open(), /Cannot verify the original/);
    assert.equal(methods('thread/resume').length, 0);
    assert.equal(methods('thread/fork').length, 0);
  });

  test(dir + ' a failed unsubscribe does not request a second fork after a successful copy', async t => {
    const { methods, control, offer, fork } = sandbox(vendor, t);
    control.unsubscribeError = { code: -32603, message: 'subscription lost' };
    const proposal = await offer();
    assert.deepEqual(await fork(proposal, { ...target, cwd }), { sessionId: 'copy', cwd });
    assert.equal(methods('thread/fork').length, 1);
    assert.equal(methods('thread/unsubscribe').length, 1);
  });

  test(dir + ' a same-provider resume keeps the original ID, never offers a fork on a transport or RPC error', async t => {
    const { methods, control, open } = sandbox(vendor, t);
    control.source.modelProvider = selected;
    control.resumeError = { code: -32600, message: 'thread is temporarily unavailable' };
    await assert.rejects(open(), error => {
      assert.match(error.message, /temporarily unavailable/);
      assert.doesNotMatch(error.message, /not found/);
      assert.notEqual(error.code, 'codex-provider-mismatch');
      return true;
    });
    assert.equal('model_context_window' in methods('thread/resume')[0].params.config, false);
    assert.equal(methods('thread/resume')[0].params.threadId, target.sessionId);
    assert.equal(methods('thread/resume')[0].params.modelProvider, selected);
    control.resumeError = undefined;
    control.resumeReply = reply();
    await assert.rejects(open(), /Unexpected Codex thread/);
    assert.equal(methods('thread/unsubscribe').length, 0);
    control.resumeReply = { thread: control.source, modelProvider: 'dshtui-first' };
    await assert.rejects(open(), /Unexpected Codex thread/);
    assert.deepEqual(methods('thread/unsubscribe').map(c => c.params.threadId), ['source']);
    assert.equal(methods('thread/fork').length, 0);
  });

  test(dir + ' native active-writer rejoin refuses a daemon serving another provider', async t => {
    const { methods, control, open } = sandbox(vendor, t);
    control.native = true;
    control.source.modelProvider = 'openai';
    control.daemon = { ...source, status: { type: 'idle' } };
    control.resumeError = { code: -32600, message: 'already has an active writer' };
    await assert.rejects(open());
    assert.ok(methods('thread/read').some(c => c.proxy));
    assert.equal(methods('thread/resume').some(c => c.proxy), false);
    control.daemon.modelProvider = 'openai';
    await assert.rejects(open());
    assert.equal(methods('thread/resume').filter(c => c.proxy).length, 1);
  });
}
