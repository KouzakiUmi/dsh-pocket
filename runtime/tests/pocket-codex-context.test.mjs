// Exercise the vendored thread options without starting a CLI or contacting a provider.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { pocketCodexWindow, patchCodexContext } from '../lib/pocket-codex-context.mjs';

test('context tiers and patch guards', () => {
  for (const model of ['gpt-6.3-astra', 'GPT-6.3', 'openai/gpt-6.3-astra', undefined]) {
    assert.equal(pocketCodexWindow(model, false), 400000);
  }
  for (const model of ['gpt-6', 'gpt-6.30', 'custom']) assert.equal(pocketCodexWindow(model, false), 500000);
  for (const model of ['gpt-6.3-astra', 'custom', undefined]) assert.equal(pocketCodexWindow(model, true), 872000);
  assert.throws(() => patchCodexContext('unrelated bundle'), /Review Pocket/);
});

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  test(root + ' Codex start/resume options retain effort and MCP settings', () => {
    const base = new URL('../' + root + '/lib/vendor/agent-backends/', import.meta.url);
    const name = 'agent-backends.mjs';
    const source = readFileSync(new URL(name, base), 'utf8');
    const manifest = JSON.parse(readFileSync(new URL('manifest.json', base), 'utf8'));
    assert.equal(manifest.files[name].sha256, createHash('sha256').update(source).digest('hex'));
    assert.equal(manifest.files[name].bytes, Buffer.byteLength(source));
    assert.ok(source.includes(pocketCodexWindow.toString()));
    assert.equal(source.split('deps.host.mcpServers, deps.host.codexExtendedContext);').length, 3);
    assert.ok(source.includes('codexExtendedContext: host.codexExtendedContext'));
    const code = source.slice(source.indexOf('function pocketCodexWindow('), source.indexOf('function fileCodexPrefs('));
    const options = runInNewContext(code + '\nresolveCodexStartOptions', {
      CODEX_MODE_PARAMS: { default: {} }, DEFAULT_CODEX_MODE: 'default',
    });
    const servers = [{name: 'sample', command: 'sample', args: []}];
    const normal = options({effort: 'high'}, {model: 'gpt-6.3-astra'}, true, servers, false);
    assert.equal(normal.config.model_context_window, 400000);
    assert.equal(normal.config.model_reasoning_effort, 'high');
    assert.equal(normal.config['mcp_servers.sample.command'], 'sample');
    assert.equal(options({model: 'custom'}, {model: 'gpt-6.3'}, true, [], false).config.model_context_window, 500000);
    assert.equal(options({model: 'gpt-6.3'}, undefined, true, [], true).config.model_context_window, 872000);
    assert.equal('model_auto_compact_token_limit' in normal.config, false);
  });
}
