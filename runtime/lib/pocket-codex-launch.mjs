// Apply to the context-patched bundle. The app-server accepts thread-local
// config on thread/start and thread/resume. Do not touch config.toml or argv.
export function patchCodexLaunch(source) {
  const replace = (before, after, count = 1) => {
    if (source.split(before).length !== count + 1) throw new Error('Review Pocket Codex launch patch: ' + before);
    source = source.replaceAll(before, () => after);
  };
  const signature = 'function resolveCodexStartOptions(prefs, config, sandboxAvailable, mcpServers, extended';
  replace(signature + ') {', signature + ', launch) {');
  const context = 'threadConfig.model_context_window = pocketCodexWindow(prefs.model ?? config?.model, extended);';
  replace(context, context + `
  const docs = launch?.project_doc_max_bytes;
  const tools = launch?.tool_output_token_limit;
  if (Number.isSafeInteger(docs) && docs >= 1024 && docs <= 1048576) threadConfig.project_doc_max_bytes = docs;
  if (Number.isSafeInteger(tools) && tools >= 512 && tools <= 65536) threadConfig.tool_output_token_limit = tools;`);
  const args = 'deps.host.mcpServers, deps.host.codexExtendedContext';
  replace(args + ');', args + ', deps.host.codexLaunch);', 2);
  const host = 'codexExtendedContext: host.codexExtendedContext';
  replace(host + ' },', host + ', codexLaunch: host.codexLaunch },');
  return source;
}
