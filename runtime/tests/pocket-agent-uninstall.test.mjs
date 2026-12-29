import test from 'node:test';
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { EventEmitter } from 'node:events';
import { registerHooks } from 'node:module';
import { existsSync, linkSync, lstatSync, readdirSync, renameSync, mkdirSync, mkdtempSync, readFileSync, rmdirSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { delimiter, dirname, join } from 'node:path';
import { tmpdir } from 'node:os';
import { installationOf } from '../bridge/dsh-go-bridge/lib/agents/agent-install.js';
import { createAgentCommands } from '../bridge/dsh-go-bridge/lib/agents/commands.js';
import { planManagedRemoval, removeManagedPaths } from '../bridge/dsh-go-bridge/lib/agents/agent-uninstall.js';

function fixture(t) {
  const root = mkdtempSync(join(tmpdir(), 'pocket-uninstall-test-'));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const packages = join(root, 'usr/local/lib/node_modules');
  const bin = join(root, 'usr/local/bin');
  const home = join(root, 'root');
  const data = join(home, '.dsh/dsh-go/agents');
  const write = (path, contents) => { mkdirSync(dirname(path), { recursive: true }); writeFileSync(path, contents); };
  const pkg = (name, version, actual = name) => {
    const folder = join(packages, name);
    write(join(folder, 'package.json'), JSON.stringify({ name: actual, version }));
    return folder;
  };
  mkdirSync(bin, { recursive: true });
  return { root, packages, bin, data, home, write, pkg };
}

test('known partial Codex is removable only inside Android managed prefix; credentials and other CLI survive', t => {
  const f = fixture(t), spec = installationOf('codex', {});
  const codex = f.pkg('@openai/codex', spec.version);
  const other = f.pkg('stranger', '1.0.0');
  const auth = join(f.home, '.codex/auth.json');
  f.write(auth, 'fixture');
  const shim = join(f.bin, 'codex');
  // Android's npm shims are POSIX symlinks. Standard Windows runners
  // cannot create file symlinks, so also exercise the equivalent no-shim case.
  const haveShim = process.platform !== 'win32';
  if (haveShim) symlinkSync('../lib/node_modules/@openai/codex/bin/codex.js', shim);
  assert.deepEqual(planManagedRemoval('codex', spec, f.data), [], 'unverified Host must not uninstall');
  const plan = planManagedRemoval('codex', spec, f.data, { root: f.root });
  assert.deepEqual(plan, haveShim ? [shim, codex] : [codex], 'broken wrapper-only installs are eligible');
  removeManagedPaths(plan);
  assert.throws(() => lstatSync(shim), { code: 'ENOENT' });
  assert.equal(existsSync(codex), false);
  assert.equal(existsSync(other), true);
  assert.equal(readFileSync(auth, 'utf8'), 'fixture');
});

test('a manually upgraded Codex with nested native dependency stays removable', t => {
  const f = fixture(t), spec = installationOf('codex', {});
  const wrapper = f.pkg('@openai/codex', '0.180.1');
  const native = join(wrapper, 'node_modules/@openai/codex-linux-arm64/package.json');
  f.write(native, '{"name":"@openai/codex","version":"0.180.1-linux-arm64"}');
  const plan = planManagedRemoval('codex', spec, f.data, { root: f.root });
  assert.deepEqual(plan, [wrapper]);
  removeManagedPaths(plan);
  assert.equal(existsSync(native), false);
});

test('a legacy native sibling must match the expected architecture', t => {
  const f = fixture(t);
  const spec = { packages: [
    { name: '@openai/codex', version: '0.179.0' },
    { name: '@openai/codex-linux-arm64', version: 'npm:@openai/codex@0.179.0-linux-arm64' },
  ] };
  const wrapper = f.pkg('@openai/codex', '0.179.0');
  const name = '@openai/codex-linux-arm64';
  const native = f.pkg(name, '0.177.4-linux-arm64', '@openai/codex');
  assert.deepEqual(planManagedRemoval('codex', spec, f.data, { root: f.root }), [wrapper, native]);
  for (const version of ['0.179.0-linux-x64', '0.179.0', 'bad']) {
    f.pkg(name, version, '@openai/codex');
    assert.deepEqual(planManagedRemoval('codex', spec, f.data, { root: f.root }), []);
  }
});

test('both verified Codex native package and wrapper are selected, unrelated executable untouched', t => {
  const f = fixture(t);
  const spec = { kind: 'npm-global', packages: [
    { name: '@openai/codex', version: '0.177.4' },
    { name: '@openai/codex-linux-arm64', version: 'npm:@openai/codex@0.177.4-linux-arm64' },
  ] };
  const wrapper = f.pkg('@openai/codex', '0.177.4');
  const native = f.pkg('@openai/codex-linux-arm64', '0.177.4-linux-arm64', '@openai/codex');
  f.write(join(f.bin, 'codex'), 'external');
  const plan = planManagedRemoval('codex', spec, f.data, { root: f.root });
  assert.deepEqual(plan, [wrapper, native]);
  removeManagedPaths(plan);
  assert.equal(readFileSync(join(f.bin, 'codex'), 'utf8'), 'external');
});

test('reject symlink escapes, unexpected package identity and the native DSH backend', t => {
  const f = fixture(t), spec = installationOf('codex', {});
  const outside = join(f.root, 'not-managed');
  const wrapper = join(f.packages, '@openai/codex');
  f.write(join(outside, 'package.json'), JSON.stringify({ name: '@openai/codex', version: spec.version }));
  mkdirSync(dirname(wrapper), { recursive: true });
  symlinkSync(outside, wrapper, process.platform === 'win32' ? 'junction' : 'dir');
  assert.deepEqual(planManagedRemoval('codex', spec, f.data, { root: f.root }), []);
  rmSync(wrapper);
  f.pkg('@openai/codex', spec.version, 'different-name');
  assert.deepEqual(planManagedRemoval('codex', spec, f.data, { root: f.root }), []);
  assert.deepEqual(planManagedRemoval('dsh', spec, f.data, { root: f.root }), []);
  assert.equal(existsSync(outside), true);
});

test('Claude dedicated SDK only; Antigravity without a receipt not removable', t => {
  const f = fixture(t), spec = { kind: 'claude-sdk', version: '1.2.3' };
  const sdk = join(f.data, 'claude-sdk');
  const auth = join(f.home, '.claude/auth.json');
  f.write(join(sdk, 'node_modules/@anthropic-ai/claude-agent-sdk/package.json'), '{"name":"@anthropic-ai/claude-agent-sdk","version":"1.2.3"}');
  f.write(auth, 'fixture');
  f.write(join(f.bin, 'agy'), 'externally installed');
  assert.deepEqual(planManagedRemoval('acp:agy', { kind: 'agy-release' }, f.data, { root: f.root }), []);
  const plan = planManagedRemoval('claude', spec, f.data, { root: f.root });
  f.write(join(sdk, 'package.json'), '{"private":true}');
  assert.deepEqual(plan, [join(sdk, 'node_modules')]);
  removeManagedPaths(plan);
  assert.equal(existsSync(join(sdk, 'node_modules')), false);
  assert.equal(existsSync(join(sdk, 'package.json')), true);
  assert.equal(existsSync(auth), true);
});

test('uninstall RPC requires literal confirmation and hands no user path to Host', async () => {
  const seen = [];
  const ops = createAgentCommands({ uninstall: id => seen.push(id) });
  await assert.rejects(ops.uninstall({ backend: 'codex' }), /confirmation/);
  await assert.rejects(ops.uninstall({ backend: 'codex', confirm: 'true' }), /confirmation/);
  assert.deepEqual(seen, []);
  await ops.uninstall({ backend: 'codex', confirm: true, path: '/not-used' });
  assert.deepEqual(seen, ['codex']);
});

function piPrefix(f, rel) {
  const packages = join(f.root, rel, 'lib/node_modules');
  const bin = join(f.root, rel, 'bin');
  mkdirSync(bin, { recursive: true });
  const pkg = (name, version, actual = name) => {
    const folder = join(packages, name);
    f.write(join(folder, 'package.json'), JSON.stringify({ name: actual, version }));
    return folder;
  };
  const install = spec => {
    const dirs = spec.packages.map(({ name, version }) => pkg(name, version));
    const shims = [];
    if (process.platform !== 'win32') {
      const piPkg = spec.packages[0].name;
      const piShim = join(bin, 'pi');
      const acpShim = join(bin, 'pi-acp');
      symlinkSync(`../lib/node_modules/${piPkg}/dist/cli.js`, piShim);
      symlinkSync('../lib/node_modules/pi-acp/dist/index.js', acpShim);
      shims.push(piShim, acpShim);
    }
    return { dirs, shims };
  };
  return { packages, bin, pkg, install };
}

test('Pi removes verified installs and shims from both usr/local and opt/dsh-app/direct, keeps config and allows redeploy', t => {
  const f = fixture(t), spec = installationOf('acp:pi', {});
  const standard = piPrefix(f, 'usr/local');
  const direct = piPrefix(f, 'opt/dsh-app/direct');
  const stdInstall = standard.install(spec);
  const directInstall = direct.install(spec);
  const stdOther = standard.pkg('stranger', '1.0.0');
  const directOther = direct.pkg('stranger', '1.0.0');
  const config = join(f.home, '.pi/agent/models.json');
  f.write(config, '{"providers":{}}');

  const plan = planManagedRemoval('acp:pi', spec, f.data, { root: f.root });
  const expected = [...stdInstall.shims, ...stdInstall.dirs, ...directInstall.shims, ...directInstall.dirs];
  assert.deepEqual(new Set(plan), new Set(expected));

  removeManagedPaths(plan);
  for (const path of expected) {
    assert.throws(() => lstatSync(path), { code: 'ENOENT' });
  }
  assert.equal(existsSync(stdOther), true);
  assert.equal(existsSync(directOther), true);
  assert.equal(readFileSync(config, 'utf8'), '{"providers":{}}');

  // Re-deploying Pi after removal succeeds and stays cleanly removable.
  const redeployed = direct.install(spec);
  const replan = planManagedRemoval('acp:pi', spec, f.data, { root: f.root });
  assert.deepEqual(new Set(replan), new Set([...redeployed.shims, ...redeployed.dirs]));
});

test('Pi direct-only install removes only opt/dsh-app/direct entries and leaves external usr/local binary untouched', t => {
  const f = fixture(t), spec = installationOf('acp:pi', {});
  const direct = piPrefix(f, 'opt/dsh-app/direct');
  const directInstall = direct.install(spec);
  const externalBin = join(f.bin, 'pi');
  f.write(externalBin, 'external');

  const plan = planManagedRemoval('acp:pi', spec, f.data, { root: f.root });
  assert.deepEqual(new Set(plan), new Set([...directInstall.shims, ...directInstall.dirs]));

  removeManagedPaths(plan);
  for (const path of [...directInstall.shims, ...directInstall.dirs]) {
    assert.throws(() => lstatSync(path), { code: 'ENOENT' });
  }
  assert.equal(readFileSync(externalBin, 'utf8'), 'external');
});

test('Pi rejects unknown version, unexpected identity and symlink escapes in opt/dsh-app/direct', t => {
  const f = fixture(t), spec = installationOf('acp:pi', {});
  const standard = piPrefix(f, 'usr/local');
  const direct = piPrefix(f, 'opt/dsh-app/direct');
  standard.install(spec);

  const primary = spec.packages[0];
  const outside = join(f.root, 'outside-pi');
  f.write(join(outside, 'package.json'), JSON.stringify({ name: primary.name, version: primary.version }));
  const escaped = join(direct.packages, primary.name);
  mkdirSync(dirname(escaped), { recursive: true });
  symlinkSync(outside, escaped, process.platform === 'win32' ? 'junction' : 'dir');
  assert.deepEqual(planManagedRemoval('acp:pi', spec, f.data, { root: f.root }), []);
  assert.equal(existsSync(outside), true);

  rmSync(escaped);
  direct.pkg(primary.name, '99.0.0');
  assert.deepEqual(planManagedRemoval('acp:pi', spec, f.data, { root: f.root }), []);

  direct.pkg(primary.name, primary.version, 'different-name');
  assert.deepEqual(planManagedRemoval('acp:pi', spec, f.data, { root: f.root }), []);
});

const agyId = 'acp:agy';
const verifyRequest = { op: 'verify-install', backend: agyId, confirm: true };

// Load real Hub/list/command/receipt code. Only the guest identity and release pin
// are synthetic. There is no test root, hash or file override on the runtime RPC.
async function agyFixture(t, runtime) {
  const f = fixture(t);
  const binary = join(f.bin, 'agy');
  const record = join(f.data, 'pocket-managed-agy.json');
  const body = Buffer.alloc(300_000, 48);
  const digest = createHash('sha256').update(body).digest('hex');
  const dir = new URL('../' + runtime + '/lib/agents/', import.meta.url);
  const unique = '?proof-test=' + encodeURIComponent(f.root);
  const hubURL = new URL('hub.js' + unique, dir).href;
  const proofURL = new URL('agent-uninstall.js' + unique, dir).href;
  const outside = await import(new URL('agent-uninstall.js', dir));
  assert.equal(outside.pocketGuestRoot(), undefined);
  assert.equal(outside.agyInstallCandidate(f.data, () => assert.fail('external host PATH access')), undefined);
  const hook = registerHooks({
    resolve(name, context, next) {
      if (context.parentURL === hubURL && name === './agent-uninstall.js') return { url: proofURL, shortCircuit: true };
      return next(name, context);
    },
    load(url, context, next) {
      if (url !== proofURL) return next(url, context);
      const source = readFileSync(new URL(url), 'utf8')
        .replace('function pocketGuestRoot() {', () => 'function pocketGuestRoot() { return ' + JSON.stringify(f.root) + ';')
        .replace("process.arch !== 'arm64'", 'false')
        .replace('354112488', String(body.length))
        .replace('1358e4e48e59cb27444b34ae3e3dd8748486100ec76d643b187adccd0d0147ab', digest);
      return { format: 'module', source, shortCircuit: true };
    },
  });
  let Hub, proof;
  try {
    Hub = (await import(hubURL)).AgentHub;
    proof = await import(proofURL);
  } finally { hook.deregister(); }
  const { createAgentCommands, runAgentCommand } = await import(new URL('commands.js', dir));
  const { AgentLogin } = await import(new URL('login.js', dir));
  const { agyRelease } = await import(new URL('agent-install.js', dir));
  const previous = agyRelease.platform;
  const home = join(f.home, '.dsh');
  const env = { PATH: f.bin, HOME: f.home, USERPROFILE: f.home, DSH_HOME: home };
  const saved = Object.fromEntries(Object.keys(env).map(key => [key, process.env[key]]));
  Object.assign(process.env, env);
  agyRelease.platform = 'linux_arm64';
  t.after(() => {
    agyRelease.platform = previous;
    for (const [key, value] of Object.entries(saved)) {
      if (value === undefined) delete process.env[key];
      else process.env[key] = value;
    }
  });
  mkdirSync(f.data, { recursive: true });
  writeFileSync(binary, body, { mode: 0o755 });
  let login = false, probes = 0;
  t.mock.method(AgentLogin.prototype, 'active', id => id === agyId && login);
  t.mock.method(AgentLogin.prototype, 'auth', async () => ({ auth: 'ok' }));
  const stub = id => ({ id, descriptor: { label: id }, async detect() {
    probes++;
    return { installed: true, version: '1.6.5' };
  } });
  const entered = Promise.withResolvers(), release = Promise.withResolvers();
  const hub = new Hub({ dataRoot: f.data, agySettingsFile: join(f.home, 'settings.json'), load: async () => ({
    claudeBackend: { ...stub('claude'), async open({ cwd }) {
      entered.resolve();
      await release.promise;
      return { cwd, ref: { sessionId: 'other' }, subscribe() {}, async history() { return []; }, async dispose() {} };
    } },
    codexBackend: stub('codex'),
    ACP_PRESETS: [{ key: 'agy', label: 'Antigravity', command: 'agy', args: ['acp'] }],
    createAcpBackend: spec => ({ ...stub('acp:' + spec.key), async open({ cwd }) {
      return { cwd, ref: { sessionId: 'synthetic' }, subscribe() {}, async history() { return []; }, async dispose() {} };
    } }),
  }) });
  t.after(() => { release.resolve(); return hub.dispose(); });
  async function holdOpening() {
    const opening = hub.start({ backendId: 'claude', target: { kind: 'create', cwd: f.home } });
    await entered.promise;
    return async () => {
      release.resolve();
      const key = await opening;
      // This reattachment completes only after every queued verification attempt.
      await hub.start({ backendId: 'claude', target: { kind: 'resume', sessionId: 'other' } });
      await hub.close(key);
    };
  }
  const ops = createAgentCommands(hub);
  const run = (payload = {}) => runAgentCommand(ops, { ...verifyRequest, ...payload });
  const list = async () => (await hub.list({ only: [agyId], refresh: true })).find(row => row.id === agyId);
  return { ...f, proof, hub, binary, record, body, list, run, holdOpening, dir, busy: value => { login = value; }, probes: () => probes };
}

for (const runtime of ['agent-host', 'bridge/dsh-go-bridge']) {
  test(runtime + ': queued verification cannot outlive its socket, owner, deadline or original file',
    { timeout: 5000 }, async t => {
      const f = await agyFixture(t, runtime);
      assert.equal((await f.list()).canVerifyInstall, true);
      const release = await f.holdOpening();
      // A command issued before an installation exists cannot adopt it later.
      const away = f.binary + '.absent';
      renameSync(f.binary, away);
      const absent = f.run();
      renameSync(away, f.binary);
      assert.equal((await absent).error.code, 'unmanaged-installation');

      const { serve } = await import(new URL('routes.js', f.dir));
      const socket = new EventEmitter();
      socket.send = () => {};
      serve(socket, f.hub);
      socket.emit('message', JSON.stringify({ ...verifyRequest, id: 1 }));
      socket.emit('close');
      await new Promise(resolve => setImmediate(resolve));

      if (runtime.startsWith('bridge/')) {
        const { createAgentRemote } = await import(new URL('remote.js', f.dir));
        for (const which of ['request', 'owner']) {
          const request = new AbortController(), owner = new AbortController();
          const peer = { principal: { kind: 'owner' }, signal: owner.signal };
          const remote = createAgentRemote({ invocation: { peer } }, { getHub: () => f.hub });
          const pending = remote.call(verifyRequest, request.signal);
          (which === 'owner' ? owner : request).abort();
          assert.equal((await pending).error.code, 'unmanaged-installation');
        }
      }

      const deadline = new AbortController();
      const timer = t.mock.method(AbortSignal, 'timeout', () => deadline.signal);
      const pending = f.run();
      timer.mock.restore();
      assert.equal(timer.mock.calls[0].arguments[0], 25_000);
      deadline.abort();
      assert.equal((await pending).error.code, 'unmanaged-installation');
      // Still at the same file and still behind the stalled open. Draining the
      // queue must not leave a receipt from any of these aborted requests.
      await release();
      assert.equal(existsSync(f.record), false);
      assert.equal((await f.list()).canVerifyInstall, true);
    });

  test(runtime + ': an identical executable appearing while queued needs fresh confirmation', async t => {
    const f = await agyFixture(t, runtime);
    await f.list();
    const release = await f.holdOpening();
    const pending = f.run();
    const next = f.binary + '.next';
    writeFileSync(next, f.body, { mode: 0o755 });
    renameSync(next, f.binary);
    await release();
    assert.equal((await pending).error.code, 'unmanaged-installation');
    assert.equal(existsSync(f.record), false);
    assert.equal((await f.run()).ok, true);
  });

  test(runtime + ': only a verified file may create missing receipt directories below a real .dsh', async t => {
    const f = await agyFixture(t, runtime);
    const parent = dirname(f.data), home = dirname(parent);
    rmdirSync(f.data);
    rmdirSync(parent);
    rmdirSync(home);
    assert.equal((await f.list()).canVerifyInstall, undefined);
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    assert.equal(existsSync(home), false);
    mkdirSync(home);
    const elsewhere = join(f.root, 'elsewhere');
    mkdirSync(elsewhere);
    symlinkSync(elsewhere, parent, process.platform === 'win32' ? 'junction' : 'dir');
    assert.equal((await f.list()).canVerifyInstall, undefined);
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    assert.deepEqual(readdirSync(elsewhere), []);
    rmSync(parent);
    assert.equal((await f.list()).canVerifyInstall, true);
    assert.equal(existsSync(parent), false);
    f.write(f.binary, Buffer.alloc(f.body.length));
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    assert.equal(existsSync(parent), false);

    // A late cancellation after creating the directory must leave no receipt.
    f.write(f.binary, f.body);
    const candidate = () => f.proof.agyInstallCandidate(f.data, () => f.binary);
    const stop = new AbortController();
    assert.equal(await f.proof.verifyAgyInstall(f.data, candidate(), () => {
      if (existsSync(f.data)) stop.abort();
      return candidate();
    }, stop.signal), false);
    assert.equal(existsSync(parent), false);
    assert.equal((await f.run()).ok, true);
    assert.equal((await f.list()).canUninstall, true);
    assert.deepEqual(readFileSync(f.binary), f.body);
  });

  test(runtime + ': only confirmed, exact, idle Antigravity recovery writes the original receipt', async t => {
    const f = await agyFixture(t, runtime);
    const creds = join(f.home, '.gemini', 'credentials');
    f.write(creds, 'fixture');
    const original = lstatSync(f.binary);
    const row = await f.list();
    assert.equal(row.canVerifyInstall, true);
    assert.equal(row.canUninstall, undefined);
    assert.equal((await f.list()).canVerifyInstall, true);
    const probes = f.probes();
    for (const payload of [{ backend: 'codex' }, { backend: undefined }, { confirm: undefined }, { confirm: 'true' }, { confirm: false }]) {
      assert.equal((await f.run(payload)).error.code, 'bad-request');
    }
    const key = await f.hub.start({ backendId: agyId, target: { kind: 'create', cwd: f.home } });
    assert.equal((await f.run()).error.code, 'agent-in-use');
    assert.equal(f.hub.liveSessions().length, 1);
    await f.hub.close(key);
    f.busy(true);
    assert.equal((await f.run()).error.code, 'agent-in-use');
    f.busy(false);
    assert.equal(existsSync(f.record), false);
    const pending = f.run({ path: creds, dataRoot: f.home, hash: 'ignored' });
    assert.equal((await f.run()).error.code, 'agent-in-use');
    await assert.rejects(f.hub.uninstall(agyId), { code: 'agent-in-use' });
    await assert.rejects(f.hub.authBackend(agyId, 'login'), { code: 'agent-in-use' });
    assert.deepEqual(await pending, { ok: true, result: { ok: true } });
    assert.equal(f.probes(), probes, 'verification must not probe or execute the CLI');
    const proof = JSON.stringify([original.dev, original.ino, original.size, original.mtimeMs, original.ctimeMs]);
    assert.equal(readFileSync(f.record, 'utf8'), proof);
    assert.deepEqual(readFileSync(f.binary), f.body);
    assert.equal(readFileSync(creds, 'utf8'), 'fixture');
    const verified = await f.list();
    assert.equal(verified.canUninstall, true);
    assert.equal(verified.canVerifyInstall, undefined);
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    assert.equal(readFileSync(f.record, 'utf8'), proof);

    // A replacement with identical bytes is no longer managed. It needs fresh consent.
    const replacement = f.binary + '.next';
    writeFileSync(replacement, f.body, { mode: 0o755 });
    renameSync(replacement, f.binary);
    assert.equal((await f.list()).canUninstall, undefined);
    assert.equal(readFileSync(f.record, 'utf8'), proof);
    assert.equal((await f.run()).ok, true);
    const restored = readFileSync(f.record, 'utf8');
    assert.notEqual(restored, proof);

    // A copy advertising the same version and length must fail the real hash check.
    const impostor = Buffer.alloc(f.body.length, 49);
    f.write(f.binary, impostor);
    assert.equal((await f.list()).canUninstall, undefined);
    const failed = await f.run({ sha256: createHash('sha256').update(impostor).digest('hex'), size: impostor.length });
    assert.equal(failed.error.code, 'unmanaged-installation');
    assert.equal(readFileSync(f.record, 'utf8'), restored);
    assert.deepEqual(readFileSync(f.binary), impostor);
    f.write(f.binary, 'wrong size');
    assert.equal((await f.list()).canVerifyInstall, undefined);
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    assert.equal(readFileSync(f.record, 'utf8'), restored);
    f.write(f.binary, f.body);

    const shadow = join(f.home, 'bin');
    mkdirSync(shadow);
    writeFileSync(join(shadow, 'agy'), f.body, { mode: 0o755 });
    process.env.PATH = [shadow, f.bin].join(delimiter);
    assert.equal((await f.list()).canVerifyInstall, undefined);
    assert.equal((await f.run({ path: f.binary })).error.code, 'unmanaged-installation');
    process.env.PATH = f.bin;
    const link = f.binary + '.link';
    linkSync(f.binary, link);
    assert.equal((await f.list()).canVerifyInstall, undefined);
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    rmSync(link);
    assert.equal(readFileSync(f.record, 'utf8'), restored);
    // Replacing the path after the descriptor check, or changing the old receipt
    // while staging a new one, cannot authorize a different file.
    for (const race of ['binary', 'record']) {
      let reads = 0;
      const approved = f.proof.agyInstallCandidate(f.data, () => f.binary);
      const verified = await f.proof.verifyAgyInstall(f.data, approved, () => {
        ++reads;
        if (race === 'binary' && reads === 2) {
          writeFileSync(replacement, f.body, { mode: 0o755 });
          renameSync(replacement, f.binary);
        }
        if (race === 'record' && reads === 3) f.write(f.record, '[1,2,3,4,5]');
        return f.proof.agyInstallCandidate(f.data, () => f.binary);
      }, new AbortController().signal);
      assert.equal(verified, false);
      assert.equal(readFileSync(f.record, 'utf8'), race === 'binary' ? restored : '[1,2,3,4,5]');
      assert.equal(readdirSync(f.data).some(name => name.startsWith('.pocket-managed-agy-')), false);
    }
    f.write(f.record, 'not an installation receipt');
    assert.equal((await f.list()).canVerifyInstall, undefined);
    assert.equal((await f.run()).error.code, 'unmanaged-installation');
    assert.equal(readFileSync(f.record, 'utf8'), 'not an installation receipt');
    if (process.platform !== 'win32') {
      rmSync(f.record);
      symlinkSync(creds, f.record);
      assert.equal((await f.run()).error.code, 'unmanaged-installation');
      rmSync(f.record);
      renameSync(f.binary, link);
      symlinkSync(link, f.binary);
      assert.equal((await f.run()).error.code, 'unmanaged-installation');
    }
    assert.equal(readFileSync(creds, 'utf8'), 'fixture');
  });
}
