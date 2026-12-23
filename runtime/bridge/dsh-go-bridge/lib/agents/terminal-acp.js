// These built-ins use the CLI's own account. No custom-agent registration,
// provider injection, or login process is needed to discover them.
export const TERMINAL_ACP = [
  { key: 'kiro', label: 'Kiro CLI', command: 'kiro-cli', login: 'kiro-cli login' },
  { key: 'perch', label: 'Perch', command: 'perch', login: 'perch login' },
  { key: 'devin', label: 'Devin', command: 'devin', login: 'devin auth login' },
];

// Augment the bundled catalog without mutating it. A future upstream preset
// with the same stable ID takes precedence over the Pocket definition.
export async function loadBundledBackends() {
  const vendor = await import('../vendor/agent-backends/agent-backends.mjs');
  const presets = [...vendor.ACP_PRESETS];
  for (const { key, label, command, login } of TERMINAL_ACP) {
    if (presets.some(spec => spec.key === key)) continue;
    presets.push({ key, label, command, args: ['acp'], versionArgs: ['--version'],
      hint: `Install ${label} on this host and run \`${login}\`.` });
  }
  return { ...vendor, ACP_PRESETS: presets };
}
