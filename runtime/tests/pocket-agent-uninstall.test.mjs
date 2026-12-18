import test from 'node:test';
import assert from 'node:assert/strict';
import { existsSync, lstatSync, mkdirSync, mkdtempSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { dirname, join } from 'node:path';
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
