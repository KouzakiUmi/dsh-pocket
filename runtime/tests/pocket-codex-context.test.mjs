// Exercise the vendored thread options without starting a CLI or contacting a provider.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { runInNewContext } from 'node:vm';
import { patchCodexUsage } from '../lib/pocket-codex-usage.mjs';
import { patchCodexLaunch } from '../lib/pocket-codex-launch.mjs';

test('launch patch rejects an unexpected upstream shape', () => {
  assert.throws(() => patchCodexLaunch('unrelated bundle'), /Review Pocket/);
});

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  test(root + ' Codex start/resume options retain effort and MCP settings', () => {
    const base = new URL('../' + root + '/lib/vendor/agent-backends/', import.meta.url);
    const name = 'agent-backends.mjs';
    const source = readFileSync(new URL(name, base), 'utf8');
    const manifest = JSON.parse(readFileSync(new URL('manifest.json', base), 'utf8'));
    assert.equal(manifest.files[name].sha256, createHash('sha256').update(source).digest('hex'));
    assert.equal(manifest.files[name].bytes, Buffer.byteLength(source));
    assert.equal(manifest.patches.includes('pocket-codex-context'), false);
    assert.ok(manifest.patches.includes('pocket-codex-usage'));
    assert.throws(() => patchCodexUsage(source), /Review Pocket/);
    assert.doesNotMatch(source, /pocketCodexWindow|codexExtendedContext|model_context_window/);
    assert.equal(source.split('deps.host.mcpServers, deps.host.codexLaunch);').length, 3);
    assert.ok(source.includes('mcpServers: host.mcpServers, codexLaunch: host.codexLaunch'));
    assert.ok(manifest.patches.includes('pocket-codex-launch'));
    const code = source.slice(source.indexOf('function resolveCodexStartOptions('), source.indexOf('function fileCodexPrefs('));
    const options = runInNewContext(code + '\nresolveCodexStartOptions', {
      CODEX_MODE_PARAMS: { default: {} }, DEFAULT_CODEX_MODE: 'default',
    });
    const servers = [{name: 'sample', command: 'sample', args: []}];
    for (const model of ['gpt-6.3-astra', 'custom', undefined]) {
      assert.equal(options({ model }, undefined, true, []).config, undefined);
    }
    const normal = options({effort: 'high'}, {model: 'gpt-6.3-astra'}, true, servers);
    assert.equal('model_context_window' in normal.config, false);
    assert.equal(normal.config.model_reasoning_effort, 'high');
    assert.equal(normal.config['mcp_servers.sample.command'], 'sample');
    assert.equal('model_auto_compact_token_limit' in normal.config, false);
    assert.equal('project_doc_max_bytes' in normal.config, false);
    assert.equal('tool_output_token_limit' in normal.config, false);
    const launch = { project_doc_max_bytes: 131072, tool_output_token_limit: 8192, sandbox: 'unsafe', model_context_window: 872000 };
    for (const config of [{ model: 'custom' }, undefined]) {
      const thread = options({ effort: 'high' }, config, true, servers, launch);
      assert.equal(thread.config.project_doc_max_bytes, 131072);
      assert.equal(thread.config.tool_output_token_limit, 8192);
      assert.equal('model_context_window' in thread.config, false);
      assert.equal(thread.config.model_reasoning_effort, 'high');
      assert.equal(thread.config['mcp_servers.sample.command'], 'sample');
      assert.equal('sandbox' in thread.config, false);
    }
    const bad = options({}, undefined, true, [], { project_doc_max_bytes: -1, tool_output_token_limit: '1234' });
    assert.equal(bad.config, undefined);
  });
}
