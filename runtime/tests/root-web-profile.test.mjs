// Run against the extracted Android image, not a desktop npm prefix.
import assert from 'node:assert/strict';
import { mkdtemp, readFile, readdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';

const prefix = process.env.DSH_ANDROID_TEST_PREFIX;
for (const legacy of [false, true]) {
  test(`web profile loads without desktop modules (legacy=${legacy})`, {
    skip: !prefix && 'set DSH_ANDROID_TEST_PREFIX to the extracted Android image prefix',
  }, async t => {
    const packages = join(resolve(prefix), 'node_modules/@deepseek-ai');
    const { loadProfileDirectory } = await import(pathToFileURL(join(packages, 'dsh-app-boot/lib/index.js')));
    const dir = await mkdtemp(join(tmpdir(), 'dsh-rc2-profile-'));
    t.after(() => rm(dir, { recursive: true, force: true }));
    const anchor = join(packages, 'dsh/package.json');
    const desktop = '@deepseek-ai/dsh-cua-bundle';
    const web = ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app'];
    const content = JSON.stringify({
      name: 'web', private: true,
      dependencies: legacy ? { [desktop]: '0.3.0-rc.1' } : {},
      dsh: { profile: { bundles: legacy ? [...web, desktop] : web } },
    });
    await writeFile(join(dir, 'package.json'), content);
    for (const readOnly of [true, false]) {
      const result = loadProfileDirectory('dsh', dir, anchor, { readOnly });
      assert.deepEqual(result.skippedBundles, []);
      assert.deepEqual(result.layers.map(layer => layer.packageName), web);
      const paths = result.layers.flatMap(layer => layer.patchPaths);
      assert(paths.some(path => path.endsWith('standard.patch.yml')));
      assert(!paths.some(path => path.endsWith('cua.patch.yml')));
      assert.deepEqual(await readdir(dir), ['package.json']);
      assert.equal(await readFile(join(dir, 'package.json'), 'utf8'), content);
    }
  });
}
