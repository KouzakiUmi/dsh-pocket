import assert from 'node:assert/strict';
import { readFile } from 'node:fs/promises';
import { createRequire } from 'node:module';
import { join, resolve } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';

const prefix = process.env.DSH_TEST_PREFIX ?? process.env.DSH_PREFIX;
test('精确相等的插件版本直接通过，区间仍交给 semver', {
  skip: !prefix && '请设置 DSH_PREFIX 指向已准备的引擎',
}, async t => {
  const boot = join(resolve(prefix), 'node_modules/@deepseek-ai/dsh-app-boot/lib/index.js');
  const semver = createRequire(boot)('semver');
  const { evaluatePluginCompatibility } = await import(pathToFileURL(boot));
  const matches = t.mock.method(semver, 'satisfies');
  const plugin = { name: 'sample', version: '1.0.0' };
  for (const version of ['0.4.0-rc.1', '0.4.0-rc.2']) {
    matches.mock.resetCalls();
    const check = range => evaluatePluginCompatibility({ ...plugin, engines: { dsh: range } }, {}, version);
    assert.equal(check(version), undefined);
    assert.equal(matches.mock.callCount(), 0);
    assert.deepEqual(check('>=1.0.0').requirements, { 'engines.dsh': '>=1.0.0' });
    assert.equal(matches.mock.callCount(), 1);
  }
});

test('bundled plugin declarations match both release candidates and the installed dependencies', {
  skip: !prefix && '请设置 DSH_PREFIX 指向已准备的引擎',
}, async () => {
  const modules = join(resolve(prefix), 'node_modules');
  const boot = join(modules, '@deepseek-ai/dsh-app-boot/lib/index.js');
  const { evaluatePluginCompatibility } = await import(pathToFileURL(boot));
  const semver = createRequire(boot)('semver');
  const read = async file => JSON.parse(await readFile(file, 'utf8'));
  const profile = new URL('../../tooling/pocket-plugins/', import.meta.url);
  const { dependencies } = await read(new URL('package.json', profile));
  const { packages } = await read(new URL('package-lock.json', profile));
  assert.deepEqual(Object.keys(dependencies).sort(), ['dsh-prompt-zh', 'dsh-subusage', 'dsh-unified-router']);
  for (const [name, version] of Object.entries(dependencies)) {
    // bundle_plugins.py checks these lock entries against the authenticated package archives.
    const manifest = { ...packages['node_modules/' + name], name };
    assert.equal(manifest.version, version);
    assert.ok(manifest.engines?.dsh || manifest.peerDependencies?.['@deepseek-ai/dsh'], name);
    for (const host of ['0.4.0-rc.1', '0.4.0-rc.2']) {
      assert.equal(evaluatePluginCompatibility(manifest, {}, host), undefined, name + ' on ' + host);
    }
    // engines.dsh takes precedence in the host checker. Verify peers independently.
    for (const [peer, range] of Object.entries(manifest.peerDependencies ?? {})) {
      const installed = await read(join(modules, peer, 'package.json'));
      assert.ok(semver.satisfies(installed.version, range, { includePrerelease: true }),
        name + ' requires ' + peer + '@' + range + ', installed ' + installed.version);
    }
  }
});
