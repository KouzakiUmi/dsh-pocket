// Match the app-server token counts already used by the context summary.
// The bundled TUI translator deducts a display reserve from both values.
export function patchCodexUsage(source) {
  const before = 'used: Math.max(0, total - 12e3), ...contextWindow === void 0 ? {} : { max: Math.max(0, contextWindow - 12e3) }';
  const after = 'used: Math.max(0, total), ...contextWindow === void 0 ? {} : { max: contextWindow }';
  if (source.split(before).length !== 2) throw new Error('Review Pocket Codex usage patch against the new bundle');
  return source.replace(before, after);
}
