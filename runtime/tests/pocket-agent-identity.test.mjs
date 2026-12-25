// Guard vendored CLI identity channels without starting an agent or contacting a provider.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readFileSync } from 'node:fs';
import { test } from 'node:test';
import { patchAgentIdentity } from '../lib/pocket-agent-identity.mjs';

test('agent identity patch removes host-owned identity metadata', () => {
  const indentations = ['          ', '        ', '    '];
  const capabilities = indent => `${indent}clientCapabilities: { fs: { readTextFile: false, writeTextFile: false }, terminal: false }`;
  const before = [
    'clientInfo: { name: "dsh-tui", title: "dsh-TUI", version: deps.clientVersion ?? "dev" }',
    '    clientVersion: host.appVersion ?? "dev",',
    '  env.CLAUDE_AGENT_SDK_CLIENT_APP = `dsh-tui/${options.appVersion ?? "dev"}`;',
    ...indentations.flatMap(indent => [
      capabilities(indent) + ',',
      `${indent}clientInfo: { name: "dsh-agent-backends", version: host.appVersion ?? "0" }`,
    ]),
  ].join('\n') + '\n';
  const after = [
    'clientInfo: { name: "codex-backend", version: "0" }',
    ...indentations.map(capabilities),
  ].join('\n') + '\n';
  assert.equal(patchAgentIdentity(before), after);
  assert.throws(() => patchAgentIdentity('unrelated bundle'), /Review Pocket agent identity patch/);
});

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  test(root + ' leaves client identity to each CLI', () => {
    const base = new URL('../' + root + '/lib/vendor/agent-backends/', import.meta.url);
    const name = 'agent-backends.mjs';
    const source = readFileSync(new URL(name, base), 'utf8');
    const manifest = JSON.parse(readFileSync(new URL('manifest.json', base), 'utf8'));
    assert.equal(manifest.files[name].sha256, createHash('sha256').update(source).digest('hex'));
    assert.equal(manifest.files[name].bytes, Buffer.byteLength(source));
    assert.ok(source.includes('clientInfo: { name: "codex-backend", version: "0" }'));
    assert.equal(source.includes('clientInfo: { name: "dsh-tui"'), false);
    assert.equal(source.includes('clientInfo: { name: "dsh-agent-backends"'), false);
    assert.equal(source.includes('CLAUDE_AGENT_SDK_CLIENT_APP ='), false);
    assert.equal(source.includes('clientVersion: host.appVersion'), false);
  });
}
