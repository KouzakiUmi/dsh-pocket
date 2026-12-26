// Keep DSH host metadata out of CLI-owned identity channels. Codex requires
// clientInfo but treats `codex-backend` as non-originating, so it retains the
// default `codex_cli_rs` originator and User-Agent. Claude's client-app
// environment variable directly customizes its User-Agent, and ACP v1
// clientInfo is optional, so neither is sent by the host.
export function patchAgentIdentity(source) {
  function once(from, to) {
    const index = source.indexOf(from);
    if (index < 0 || source.indexOf(from, index + 1) !== -1) {
      throw new Error('Review Pocket agent identity patch against the new bundle: ' + from);
    }
    source = source.slice(0, index) + to + source.slice(index + from.length);
  }

  once(
    'clientInfo: { name: "dsh-tui", title: "dsh-TUI", version: deps.clientVersion ?? "dev" }',
    'clientInfo: { name: "codex-backend", version: "0" }',
  );
  once('    clientVersion: host.appVersion ?? "dev",\n', '');
  once('  env.CLAUDE_AGENT_SDK_CLIENT_APP = `dsh-tui/${options.appVersion ?? "dev"}`;\n', '');

  for (const indent of ['          ', '        ', '    ']) {
    once(
      `${indent}clientCapabilities: { fs: { readTextFile: false, writeTextFile: false }, terminal: false },\n` +
      `${indent}clientInfo: { name: "dsh-agent-backends", version: host.appVersion ?? "0" }\n`,
      `${indent}clientCapabilities: { fs: { readTextFile: false, writeTextFile: false }, terminal: false }\n`,
    );
  }
  return source;
}

// The channel store can outlive an upgrade. Filter again where the backend
// constructs the launch environment, including Claude's pinned settings.
export function patchAgentLaunchIdentity(source) {
  const replacements = [
    ["import { createRequire as __dshGoCreateRequire } from 'node:module';",
      "import { createRequire as __dshGoCreateRequire } from 'node:module';\nimport { agentEnvironment as pocketAgentEnvironment } from '../../agents/identity.js';"],
    ['  return env;\n}\nfunction readClaudeVersion(', '  return pocketAgentEnvironment(env);\n}\nfunction readClaudeVersion('],
    ['  const channel = options.channel;\n  const channelShapesSpawn',
      '  const channel = options.channel && { ...options.channel, env: pocketAgentEnvironment(options.channel.env) };\n  const channelShapesSpawn'],
    ['  return { ...env, ...extra };\n}\nfunction codexTemp(',
      '  return pocketAgentEnvironment({ ...env, ...extra });\n}\nfunction codexTemp('],
    ['        env: { ...process.env, ...launch.env },\n        stdio:',
      '        env: pocketAgentEnvironment({ ...process.env, ...launch.env }),\n        stdio:'],
  ];
  for (const [from, to] of replacements) {
    if (source.indexOf(from) < 0 || source.indexOf(from) !== source.lastIndexOf(from)) {
      throw new Error('Review Pocket launch identity patch against the new bundle: ' + from);
    }
    source = source.replace(from, to);
  }
  return source;
}
