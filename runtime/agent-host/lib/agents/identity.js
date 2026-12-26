// Identity belongs to the CLI that originated the request. A saved channel may
// supply routing and tenant headers but never impersonate a different client.
const IDENTITY_HEADERS = new Set([
  'user-agent', 'originator', 'x-originator', 'x-user-agent',
  'x-client-name', 'x-client-version', 'x-client-info', 'x-app-name', 'x-app-version',
  'x-sdk-name', 'x-sdk-version', 'x-goog-api-client', 'x-codex-beta-features',
  'x-stainless-lang', 'x-stainless-package-version', 'x-stainless-os', 'x-stainless-arch',
  'x-stainless-runtime', 'x-stainless-runtime-version', 'x-stainless-retry-count',
  'x-stainless-timeout',
]);

export function isAgentIdentityHeader(name) {
  return IDENTITY_HEADERS.has(name.trim().toLowerCase());
}

export function channelHeaders(headers) {
  return Object.fromEntries(Object.entries(headers ?? {}).filter(([name]) => !isAgentIdentityHeader(name)));
}

// Apply at launch as well as at profile creation: existing installations may
// still have older channel env snapshots. Never rewrite the parent environment.
export function agentEnvironment(source) {
  const result = {};
  for (const [name, value] of Object.entries(source ?? {})) {
    const key = name.toUpperCase();
    if (key === 'CODEX_INTERNAL_ORIGINATOR_OVERRIDE' || key === 'CLAUDE_AGENT_SDK_CLIENT_APP' ||
        key === 'CLAUDE_CODE_ENTRYPOINT' || /(?:^|_)(?:USER_?AGENT|ORIGINATOR)(?:_OVERRIDE)?$/.test(key)) continue;
    if (key === 'ANTHROPIC_CUSTOM_HEADERS' && typeof value === 'string') {
      const lines = value.split(/[\r\n]+/).filter(line => {
        const colon = line.indexOf(':');
        return colon > 0 && !isAgentIdentityHeader(line.slice(0, colon));
      });
      if (lines.length) result[name] = lines.join('\n');
    } else {
      result[name] = value;
    }
  }
  return result;
}
