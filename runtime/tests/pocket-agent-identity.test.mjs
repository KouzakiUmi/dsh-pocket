// Guard vendored CLI identity channels without starting an agent or contacting a provider.
import assert from 'node:assert/strict';
import { createHash } from 'node:crypto';
import { readdirSync, readFileSync } from 'node:fs';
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

const count = (source, pattern) => source.match(pattern)?.length ?? 0;

// The source from the line declaring `from` up to `to`.
function between(source, from, to) {
  const start = source.indexOf(from);
  const end = source.indexOf(to, start);
  assert.ok(start >= 0 && end > start, `Review the vendored ${from}`);
  return source.slice(start, end);
}

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  const lib = new URL('../' + root + '/lib/', import.meta.url);
  const bundle = readFileSync(new URL('vendor/agent-backends/agent-backends.mjs', lib), 'utf8');

  test(root + ' sends no identity beyond the Codex handshake', () => {
    // A renamed or added handshake field, header or SDK variable must be reviewed here.
    assert.equal(count(bundle, /\bclientInfo\b/g), 1);
    assert.equal(count(bundle, /\.request\("initialize"/g), 3);
    assert.equal(count(bundle, /CLAUDE_AGENT_SDK/g), 0);
    assert.equal(count(bundle, /["'`]user-agent["'`]|["'`]originator["'`]/gi), 0);
    // Each appears only in the list of inherited variables to remove.
    assert.equal(count(bundle, /CLAUDE_CODE_ENTRYPOINT/g), 1);
    assert.equal(count(bundle, /CODEX_INTERNAL_ORIGINATOR_OVERRIDE/g), 1);
  });

  test(root + ' removes inherited identity variables before starting Claude and Codex', () => {
    const claude = new Function(
      between(bundle, 'var SCRUBBED_EXACT = [', 'function whichAll(') +
      between(bundle, 'function buildClaudeEnv(', 'function readClaudeVersion(') + 'return buildClaudeEnv;',
    )();
    const codex = new Function(
      between(bundle, 'var SCRUBBED_EXACT2 = [', 'function codexTemp(') + 'return buildCodexEnv;',
    )();

    assert.deepEqual(
      claude({ base: { PATH: '/usr/bin', CLAUDE_CODE_ENTRYPOINT: 'host' }, appVersion: '9.9.9' }),
      { PATH: '/usr/bin', CLAUDE_CODE_EMIT_SESSION_STATE_EVENTS: '1' },
    );
    const env = codex({ PATH: '/usr/bin', CODEX_INTERNAL_ORIGINATOR_OVERRIDE: 'host' });
    assert.equal(env.CODEX_INTERNAL_ORIGINATOR_OVERRIDE, undefined);
    assert.equal(env.PATH, '/usr/bin');
  });

  test(root + ' host code never names a client identity of its own', () => {
    const identity = /user-?agent|originator|clientInfo|CLAUDE_AGENT_SDK|CLAUDE_CODE_ENTRYPOINT/gi;
    const found = {};
    for (const file of readdirSync(lib, { recursive: true })) {
      const path = file.replaceAll('\\', '/');
      if (!/\.[cm]?js$/.test(path) || path.startsWith('vendor/')) continue;
      const matches = readFileSync(new URL(path, lib), 'utf8').match(identity);
      if (matches) found[path] = matches;
    }
    // The gateway's allow list for forwarding what the CLI itself sent.
    assert.deepEqual(found, { 'agents/gateway.js': ['user-agent', 'originator'] });
  });
}
