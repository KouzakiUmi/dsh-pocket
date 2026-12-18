// Exercise Antigravity (acp:agy) model config compatibility in both vendored mirrors without spawning any CLI.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';

const plain = (value) => JSON.parse(JSON.stringify(value));

function loadAcpConfig(source) {
  const start = source.indexOf('var record4 = ');
  const end = source.indexOf('// ../../../../dshtui/wt-agent-backends/src/backends/acp/auth.ts');
  assert.ok(start !== -1 && end !== -1 && end > start, 'AcpConfig section must exist in agent-backends.mjs');
  return runInNewContext(source.slice(start, end) + '\nAcpConfig', {});
}

const LEGACY_MODELS = {
  currentModelId: 'gemini-2.5-pro',
  availableModels: [
    { modelId: 'gemini-2.5-pro', name: 'Gemini 2.5 Pro', description: 'Default' },
    { modelId: 'claude-sonnet-4', name: 'Claude Sonnet 4' },
  ],
};

function makeModelOption(currentValue = 'gemini-2.5-pro', options = [
  { value: 'gemini-2.5-pro', name: 'Gemini 2.5 Pro' },
  { value: 'claude-sonnet-4', name: 'Claude Sonnet 4' },
]) {
  return {
    id: 'model',
    type: 'select',
    category: 'model',
    currentValue,
    options,
  };
}

function makeModeOption(currentValue = 'auto') {
  return {
    id: 'mode',
    type: 'select',
    category: 'mode',
    currentValue,
    options: [
      { value: 'auto', name: 'Auto' },
      { value: 'code', name: 'Code' },
    ],
  };
}

test('both vendored agent-backends mirrors and manifests match identically', () => {
  const hostBase = new URL('../agent-host/lib/vendor/agent-backends/', import.meta.url);
  const bridgeBase = new URL('../bridge/dsh-go-bridge/lib/vendor/agent-backends/', import.meta.url);
  const hostSource = readFileSync(new URL('agent-backends.mjs', hostBase), 'utf8');
  const bridgeSource = readFileSync(new URL('agent-backends.mjs', bridgeBase), 'utf8');
  assert.equal(hostSource, bridgeSource);
  assert.equal(
    readFileSync(new URL('manifest.json', hostBase), 'utf8'),
    readFileSync(new URL('manifest.json', bridgeBase), 'utf8'),
  );
  assert.ok(hostSource.includes('agyModelCompat: true'), 'openAcpSession must enable agyModelCompat when agy is true');
});

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  test(`${root}: manifest integrity includes pocket-agy-model patch`, () => {
    const base = new URL(`../${root}/lib/vendor/agent-backends/`, import.meta.url);
    const source = readFileSync(new URL('agent-backends.mjs', base), 'utf8');
    const manifest = JSON.parse(readFileSync(new URL('manifest.json', base), 'utf8'));
    assert.ok(manifest.patches.includes('pocket-codex-context'));
    assert.ok(manifest.patches.includes('pocket-agy-model'));
    assert.equal(manifest.files['agent-backends.mjs'].sha256, createHash('sha256').update(source).digest('hex'));
    assert.equal(manifest.files['agent-backends.mjs'].bytes, Buffer.byteLength(source));
  });

  test(`${root}: AGY empty or model-less configOptions does not shadow legacy models`, async () => {
    const base = new URL(`../${root}/lib/vendor/agent-backends/`, import.meta.url);
    const AcpConfig = loadAcpConfig(readFileSync(new URL('agent-backends.mjs', base), 'utf8'));

    const calls = [];
    const emitted = [];
    const pickedSaved = [];
    const config = new AcpConfig(
      async (method, params, receive) => {
        calls.push({ method, params });
        receive?.({});
      },
      (events) => emitted.push(...events),
      { agyModelCompat: true, picked: (settings) => pickedSaved.push(settings) },
    );

    config.seed({
      models: LEGACY_MODELS,
      configOptions: [makeModeOption()],
    });

    assert.ok(config.models !== undefined, 'legacy models must remain exposed when configOptions lacks model');
    assert.equal(config.model, 'gemini-2.5-pro');
    assert.equal(config.models.current().model, 'gemini-2.5-pro');
    assert.deepEqual(plain(await config.models.list()), [
      { id: 'gemini-2.5-pro', label: 'Gemini 2.5 Pro', description: 'Default' },
      { id: 'claude-sonnet-4', label: 'Claude Sonnet 4' },
    ]);

    const res = await config.models.set({ model: 'claude-sonnet-4' });
    assert.deepEqual(plain(res), { kind: 'switched' });
    assert.deepEqual(plain(calls), [{ method: 'session/set_model', params: { modelId: 'claude-sonnet-4' } }]);
    assert.equal(config.model, 'claude-sonnet-4');
    assert.equal(config.models.current().model, 'claude-sonnet-4');
    assert.deepEqual(plain(emitted), [{ type: 'model.changed', model: 'claude-sonnet-4', source: 'user' }]);
    assert.deepEqual(plain(pickedSaved), [{ model: 'claude-sonnet-4' }]);

    // Empty configOptions shell with empty model.options must also fall back to legacyModels.
    const emptyShellConfig = new AcpConfig(
      async (_method, _params, receive) => receive?.({}),
      () => {},
      { agyModelCompat: true },
    );
    emptyShellConfig.seed({
      models: LEGACY_MODELS,
      configOptions: [makeModelOption('', [])],
    });
    assert.equal(emptyShellConfig.models?.current().model, 'gemini-2.5-pro');
    assert.equal((await emptyShellConfig.models?.list())?.length, 2);
  });

  test(`${root}: AGY resume current wins over a selector retained from load`, async () => {
    const base = new URL(`../${root}/lib/vendor/agent-backends/`, import.meta.url);
    const AcpConfig = loadAcpConfig(readFileSync(new URL('agent-backends.mjs', base), 'utf8'));
    for (const configOptions of [undefined, [], [makeModeOption()]]) {
      const config = new AcpConfig(() => {}, () => {}, { agyModelCompat: true });
      config.seed({ configOptions: [makeModelOption()] });
      const models = { ...LEGACY_MODELS, currentModelId: 'claude-sonnet-4' };
      const events = config.seed({ models, configOptions });
      assert.equal(config.model, models.currentModelId);
      assert.equal(config.models.current().model, models.currentModelId);
      assert.equal((await config.models.list()).length, 2);
      assert.deepEqual(plain(events.filter(e => e.type === 'model.changed')),
        [{ type: 'model.changed', model: models.currentModelId, source: 'resume' }]);
    }
  });

  test(`${root}: AGY delayed config_option_update arrival and partial resume snapshots preserve model options`, async () => {
    const base = new URL(`../${root}/lib/vendor/agent-backends/`, import.meta.url);
    const AcpConfig = loadAcpConfig(readFileSync(new URL('agent-backends.mjs', base), 'utf8'));

    const calls = [];
    const config = new AcpConfig(
      async (method, params, receive) => {
        calls.push({ method, params });
        receive?.({ configOptions: [makeModeOption(), makeModelOption(params.value)] });
      },
      () => {},
      { agyModelCompat: true },
    );

    // 1) Start with empty configOptions (no models yet).
    config.seed({ configOptions: [] });
    assert.equal(config.models, undefined);

    // 2) Delayed config_option_update delivers model selector (even with category omitted for id="model").
    const delayedEvents = config.update({
      sessionUpdate: 'config_option_update',
      configOptions: [
        {
          id: 'model',
          type: 'select',
          currentValue: 'gemini-2.5-pro',
          options: [
            { value: 'gemini-2.5-pro', name: 'Gemini 2.5 Pro' },
            { value: 'claude-sonnet-4', name: 'Claude Sonnet 4' },
          ],
        },
      ],
    });
    assert.deepEqual(plain(delayedEvents), [{ type: 'model.changed', model: 'gemini-2.5-pro', source: 'settings' }]);
    assert.equal(config.models?.current().model, 'gemini-2.5-pro');
    assert.equal((await config.models?.list())?.length, 2);

    // 3) Partial mode-only config_option_update or empty session/resume must not clobber model options.
    const partialEvents = config.update({
      sessionUpdate: 'config_option_update',
      configOptions: [makeModeOption('code')],
    });
    assert.deepEqual(plain(partialEvents), [{ type: 'mode.changed', modeId: 'code' }]);
    assert.equal((await config.models?.list())?.length, 2);

    const emptyResumeEvents = config.seed({ configOptions: [] });
    assert.deepEqual(plain(emptyResumeEvents), []);
    assert.equal((await config.models?.list())?.length, 2);

    // 4) Switching now uses session/set_config_option.
    const switchResult = await config.models.set({ model: 'claude-sonnet-4' });
    assert.deepEqual(plain(switchResult), { kind: 'switched' });
    assert.equal(calls[0].method, 'session/set_config_option');
    assert.equal(config.models.current().model, 'claude-sonnet-4');
  });

  test(`${root}: AGY models.set refuses inconsistent configOptions or set_model responses without mutating picked`, async () => {
    const base = new URL(`../${root}/lib/vendor/agent-backends/`, import.meta.url);
    const AcpConfig = loadAcpConfig(readFileSync(new URL('agent-backends.mjs', base), 'utf8'));

    // Mismatched currentValue in session/set_config_option response.
    const emittedMismatch = [];
    const pickedMismatch = [];
    let nextResponse = { configOptions: [makeModelOption('gemini-2.5-pro')] };
    const cfg1 = new AcpConfig(
      async (_method, _params, receive) => receive?.(nextResponse),
      (events) => emittedMismatch.push(...events),
      { agyModelCompat: true, picked: (s) => pickedMismatch.push(s) },
    );
    cfg1.seed({ configOptions: [makeModelOption('gemini-2.5-pro')] });

    const refusedMismatch = await cfg1.models.set({ model: 'claude-sonnet-4' });
    assert.equal(refusedMismatch.kind, 'refused');
    assert.match(refusedMismatch.reason, /kept model gemini-2\.5-pro/);
    assert.equal(cfg1.models.current().model, 'gemini-2.5-pro');
    assert.equal(emittedMismatch.length, 0);
    assert.equal(pickedMismatch.length, 0);

    // Missing model category in session/set_config_option response.
    nextResponse = { configOptions: [makeModeOption()] };
    const refusedMissing = await cfg1.models.set({ model: 'claude-sonnet-4' });
    assert.equal(refusedMissing.kind, 'refused');
    assert.match(refusedMissing.reason, /no model configuration/);
    assert.equal(cfg1.models.current().model, 'gemini-2.5-pro');
    assert.equal((await cfg1.models.list()).length, 2);
    assert.equal(pickedMismatch.length, 0);

    // Legacy session/set_model returning mismatched currentModelId or unknown model.
    const pickedLegacy = [];
    const cfgLegacy = new AcpConfig(
      async (_method, _params, receive) => receive?.({ currentModelId: 'gemini-2.5-pro' }),
      () => {},
      { agyModelCompat: true, picked: (s) => pickedLegacy.push(s) },
    );
    cfgLegacy.seed({ models: LEGACY_MODELS, configOptions: [] });

    const refusedUnknown = await cfgLegacy.models.set({ model: 'non-existent-model' });
    assert.equal(refusedUnknown.kind, 'refused');
    const refusedLegacyMismatch = await cfgLegacy.models.set({ model: 'claude-sonnet-4' });
    assert.equal(refusedLegacyMismatch.kind, 'refused');
    assert.equal(cfgLegacy.models.current().model, 'gemini-2.5-pro');
    assert.equal(pickedLegacy.length, 0);
  });

  test(`${root}: non-AGY ACP agents keep original configOptions and set behavior unchanged`, async () => {
    const base = new URL(`../${root}/lib/vendor/agent-backends/`, import.meta.url);
    const AcpConfig = loadAcpConfig(readFileSync(new URL('agent-backends.mjs', base), 'utf8'));

    const generic = new AcpConfig(
      async (_method, _params, receive) => receive?.({ configOptions: [makeModelOption('gemini-2.5-pro')] }),
      () => {},
    );

    // Without agyModelCompat, empty configOptions continues to shadow legacy models.
    generic.seed({ models: LEGACY_MODELS, configOptions: [] });
    assert.equal(generic.models, undefined);

    // Without agyModelCompat, set_config_option with snapshot does not apply AGY mismatch refusal.
    generic.seed({ configOptions: [makeModelOption('gemini-2.5-pro')] });
    const result = await generic.models.set({ model: 'claude-sonnet-4' });
    assert.deepEqual(plain(result), { kind: 'switched' });
  });
}
