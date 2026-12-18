// Apply after esbuild. Fail on an upstream shape change so an update cannot
// silently drop the Host's context preference or modify a different backend.
export function pocketCodexWindow(model, extended) {
  if (extended === true) return 872000;
  const name = typeof model === 'string' ? model.trim() : '';
  // Codex may not name the default model until after thread/start.
  return !name || /(?:^|\/)(?:gpt[- ]?)?6\.3(?:$|[- :])/i.test(name) ? 400000 : 500000;
}

export function patchCodexContext(source) {
  function once(from, to) {
    const index = source.indexOf(from);
    if (index < 0 || source.indexOf(from, index + 1) !== -1) {
      throw new Error('Review Pocket Codex context patch against the new bundle: ' + from);
    }
    source = source.slice(0, index) + to + source.slice(index + from.length);
  }
  once('function resolveCodexStartOptions(prefs, config, sandboxAvailable, mcpServers) {',
    pocketCodexWindow.toString() + '\nfunction resolveCodexStartOptions(prefs, config, sandboxAvailable, mcpServers, extended) {');
  const effort = 'const threadConfig = prefs.effort === void 0 ? {} : { model_reasoning_effort: prefs.effort };';
  once(effort, effort + '\n  threadConfig.model_context_window = pocketCodexWindow(prefs.model ?? config?.model, extended);');
  for (const prefix of ['startPrefs, deps.config', '}, void 0']) {
    once(prefix + ', deps.host.sandboxAvailable, deps.host.mcpServers);',
      prefix + ', deps.host.sandboxAvailable, deps.host.mcpServers, deps.host.codexExtendedContext);');
  }
  const host = 'host: { debug: host.debug, locale: host.locale, sandboxAvailable: host.sandboxAvailable, mcpServers: host.mcpServers';
  once(host + ' },', host + ', codexExtendedContext: host.codexExtendedContext },');
  return source;
}
