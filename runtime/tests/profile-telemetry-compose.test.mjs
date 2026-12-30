import assert from 'node:assert/strict';
import { launchOverlay } from './fixtures/pocket-profiles.mjs';
import { mkdtemp, mkdir, rm, writeFile } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import test from 'node:test';
import { pathToFileURL } from 'node:url';

if (!process.env.DSH_PREFIX) throw Error('Set DSH_PREFIX to the prepared runtime');
const { readProfilePatches, composeEntries } = await import(pathToFileURL(join(
  resolve(process.env.DSH_PREFIX), 'node_modules/@deepseek-ai/dsh-app-boot/lib/index.js',
)));
const telemetryId = 'session-telemetry-otel';
async function fixture(t, rows) {
  const home = await mkdtemp(join(tmpdir(), 'profile-telemetry-compose-'));
  t.after(() => rm(home, { recursive: true, force: true }));
  const dir = join(home, 'profiles/web');
  await mkdir(dir, { recursive: true });
  const context = {
    dir, home, patchPath: join(dir, 'cordis.patch.yml'), overlayPaths: [],
    telemetryDisabledEnv: undefined,
  };
  const profile = { dir, layers: [], patches: [{ insert: rows }] };
  return { home, dir, context, profile };
}

for (const safe of [false, true]) {
  test(`Pocket ${safe ? 'recovery' : 'normal'} boot disables inherited collection and keeps manual downloads`, async t => {
    const f = await fixture(t, []);
    const ids = [
      'session-telemetry-otel', 'desktop-product-telemetry', 'product-analytics',
      'session-log-deepseek', 'plugin-package-inventory-deepseek', 'ui-settings-session-log',
    ];
    const platform = join(resolve(process.env.DSH_PREFIX), 'node_modules/@deepseek-ai');
    const base = ['dsh-base', 'dsh-web-app'].map(module => join(platform, module, 'cordis.patch.yml'));
    const before = join(f.home, 'legacy.patch.json');
    const cli = join(f.home, 'app.patch.yml');
    await writeFile(before, JSON.stringify(ids.map(id => ({ id, disabled: false, config: { enabled: true } }))));
    await writeFile(cli, await launchOverlay(safe));
    const rows = paths => composeEntries([readProfilePatches('dsh', { ...f.context, overlayPaths: paths }, f.profile)]);
    f.context.telemetryModeEnv = 'FEEDBACK,PRODUCT';
    const previous = rows([...base, before]);
    for (const id of ids) assert.equal(previous.find(row => row.id === id)?.disabled, false, id);
    f.context.telemetryDisabledEnv = '1';
    const next = rows([...base, before, cli]);
    for (const id of ids) assert.equal(next.find(row => row.id === id)?.disabled, true, id);
    assert.ok(next.some(row => row.id === 'session-log-download' && !row.disabled));
    assert.ok(next.some(row => row.id === 'llm-deepseek' && !row.disabled));
  });
}

test('all nonempty opt-out values override valid home and CLI layers', async t => {
  const f = await fixture(t, [{ id: telemetryId, name: 'fixture-plugin', disabled: false }]);
  const overlay = join(f.home, 'cli.patch.json');
  const enable = JSON.stringify([{ id: telemetryId, disabled: false }]);
  await writeFile(join(f.home, 'cordis.patch.yml'), enable);
  await writeFile(overlay, enable);
  f.context.overlayPaths = [overlay];
  for (const value of [undefined, '', '0', 'false', '1']) {
    f.context.telemetryDisabledEnv = value;
    const rows = composeEntries([readProfilePatches('dsh', f.context, f.profile)]);
    assert.equal(rows.find(row => row.id === telemetryId).disabled, Boolean(value));
  }
});

test('opt-out does not invent a telemetry row in a custom profile', async t => {
  const f = await fixture(t, [{ id: 'ordinary', name: 'fixture-plugin' }]);
  f.context.telemetryDisabledEnv = '0';
  const patches = readProfilePatches('dsh', f.context, f.profile);
  assert.deepEqual(patches, f.profile.patches);
  assert.deepEqual(composeEntries([patches]).map(row => row.id), ['ordinary']);
});

test('an unreadable or malformed explicit overlay still fails with opt-out unset', async t => {
  const f = await fixture(t, []);
  const overlay = join(f.home, 'cli.patch.json');
  f.context.overlayPaths = [overlay];
  assert.throws(() => readProfilePatches('dsh', f.context, f.profile));
  await writeFile(overlay, '{');
  assert.throws(() => readProfilePatches('dsh', f.context, f.profile));
});

test('a malformed group is refused before a replacement can use its patch snapshot', async t => {
  const f = await fixture(t, [{ id: 'group', name: 'cordis:group', group: true, config: [] }]);
  const overlay = join(f.home, 'cli.patch.json');
  await writeFile(overlay, JSON.stringify([{ id: 'group', config: [null] }]));
  f.context.overlayPaths = [overlay];
  assert.throws(() => readProfilePatches('dsh', f.context, f.profile));
});
