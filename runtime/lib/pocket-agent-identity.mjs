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
