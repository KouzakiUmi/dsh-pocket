// Install after pocket-codex-launch. Only a separate, confirmed request can fork.
// Codex persists the provider on each thread. Even a successful resume can be
// unsafe: when both providers exist, Codex will continue with the OLD provider.
function pocketCodexProvider(config, env, launch, profile) {
  const configured = str3(config?.model_provider);
  const id = launch.provider ?? (config && (configured || 'openai'));
  if (!id || (launch.provider && configured && configured !== id)) return;
  const row = rec4(config?.model_providers?.[id]);
  const addresses = launch.provider ? [profile?.baseUrl] : [
    row?.base_url, config?.openai_base_url, config?.chatgpt_base_url,
    Object.entries(env).find(([key]) => key.toUpperCase() === 'OPENAI_BASE_URL')?.[1]
  ];
  const deployment = [];
  for (const value of addresses) {
    if (!value) { deployment.push(null); continue; }
    if (!URL.canParse(value)) return;
    const url = new URL(value);
    deployment.push(url.origin + url.pathname);
  }
  const fingerprint = createHash5('sha256').update(JSON.stringify([id, deployment])).digest('hex');
  const name = str3(launch.provider ? profile?.name : row?.name)?.trim() ?? '';
  const label = name.length <= 64 && /^[\p{L}\p{N}][\p{L}\p{N} _()-]{0,63}$/u.test(name) &&
    !/(?:sk-|bearer|token|password|api[ _-]?key|secret|[a-z0-9_-]{24})/iu.test(name) ? name : 'Codex';
  return { id, fingerprint, label };
}

function pocketCodexVerifyResume(deps) {
  const route = deps.providerRoute;
  const source = deps.sourceThread;
  if (deps.sourceReadError) throw deps.sourceReadError;
  if (source?.id !== deps.target.sessionId || !str3(source?.modelProvider)?.trim()) {
    throw new Error('Cannot verify the original Codex thread');
  }
  if (!route) throw new Error('Cannot verify the selected Codex provider');
  if (source.modelProvider === route.id) return;
  const error = new Error('This Codex conversation belongs to a different provider');
  error.code = 'codex-provider-mismatch';
  // Only the host compares these. Do not serialize provider metadata to clients.
  throw Object.defineProperties(error, {
    expectedProvider: { value: route.id },
    providerLabel: { value: route.label },
    providerFingerprint: { value: route.fingerprint }
  });
}

function pocketCodexCheckReply(response, id, provider) {
  const thread = response?.thread;
  if (thread?.id !== id || (provider && (response.modelProvider !== provider ||
    (thread.modelProvider && thread.modelProvider !== provider)))) {
    throw new Error('Unexpected Codex thread or provider');
  }
}

async function pocketCodexFork(target, host, expectedProvider, providerFingerprint, options = {}) {
  if (target?.kind !== 'resume' || !str3(target.sessionId)?.trim() ||
      !str3(expectedProvider)?.trim() || !/^[a-f0-9]{64}$/.test(providerFingerprint)) {
    throw new Error('Invalid Codex fork request');
  }
  const runtime = await prepareCodexRuntime(target, host, options);
  const { hub, sourceThread: source, providerRoute: route } = runtime;
  let childId;
  try {
    if (!route || !runtime.config || route.id !== expectedProvider || route.fingerprint !== providerFingerprint ||
        !source || source.id !== target.sessionId || !str3(source.modelProvider)?.trim() ||
        source.modelProvider === route.id || source.ephemeral === true || source.status?.type === 'active' ||
        !str3(source.cwd)?.trim() || (target.cwd !== undefined && target.cwd !== source.cwd)) {
      throw new Error('Codex provider or original thread changed');
    }
    const prefs = options.prefs ?? (host.dataDir === undefined ? memoryCodexPrefs() : fileCodexPrefs(host.dataDir, host.debug));
    const { startOverrides } = pocketCodexStartOptions({ ...runtime, host, prefs });
    const generation = hub.generation;
    const answer = await hub.call(CLIENT.threadFork, {
      threadId: source.id,
      ...startOverrides,
      modelProvider: route.id,
      cwd: source.cwd,
      ephemeral: false,
      excludeTurns: true
    });
    const thread = answer?.thread;
    const id = str3(thread?.id);
    if (!id || id === source.id || !/^[a-z0-9_-]{1,128}$/i.test(id)) throw new Error('Invalid Codex fork identity');
    childId = id;
    if (generation !== hub.generation || thread.forkedFromId !== source.id ||
        thread.modelProvider !== route.id || answer.modelProvider !== route.id ||
        thread.cwd !== source.cwd || answer.cwd !== source.cwd || thread.ephemeral === true) {
      throw new Error('Unexpected Codex fork origin, provider or directory');
    }
    return { sessionId: id, cwd: source.cwd };
  } finally {
    try {
      // A completed fork stays committed even if shutdown loses its reply.
      // Do not ask the caller to repeat a successful non-idempotent RPC.
      if (childId) await hub.call(CLIENT.threadUnsubscribe, { threadId: childId }, { timeoutMs: 5000 })
        .catch(() => host.debug('codex: fork unsubscribe was not acknowledged'));
    } finally {
      runtime.release();
    }
  }
}

export function patchCodexFork(source) {
  const replace = (before, after) => {
    if (source.split(before).length !== 2) throw new Error('Review Pocket Codex fork patch: ' + before);
    source = source.replace(before, () => after);
  };
  // Capture the recorded provider even for a resume with an explicit cwd.
  const location = '    let locationKnown = true;';
  replace(location + '\n    if (target.kind === "resume" && target.cwd === void 0) {',
    location + '\n    let sourceThread, sourceReadError;\n    if (target.kind === "resume") {');
  replace(`        const recorded = str3(rec4(answer?.thread)?.cwd);
        if (recorded === void 0 || recorded === "") locationKnown = false;
        else cwd = recorded;
      } catch {
        locationKnown = false;
      }`, `        sourceThread = rec4(answer?.thread);
        if (target.cwd === void 0) {
          const recorded = str3(sourceThread?.cwd);
          if (recorded === void 0 || recorded === "") locationKnown = false;
          else cwd = recorded;
        }
      } catch (error) {
        sourceReadError = error;
        locationKnown = target.cwd !== void 0;
      }`);
  const route = '    const route = codexAuthRoute(config, env, launch.provider !== void 0);';
  replace(route, route + '\n    const providerRoute = pocketCodexProvider(config, env, launch, profile);');
  const catalog = '      catalogSource: catalogSource(settings.env, hub.info?.codexHome),';
  replace(catalog, '      sourceThread,\n      sourceReadError,\n      providerRoute,\n' + catalog);

  // Native rejoin is only valid for an idle thread in the same deployment.
  const daemon = '        const daemonAuth = acquireCodexAuth({ hub: daemon, cwd: daemonCwd, config: daemonConfig, env, externalAllowed: false, debug: host.debug });';
  replace(daemon, `        const daemonRoute = pocketCodexProvider(daemonConfig, env, launch, profile);
        if (!daemonRoute || daemonRoute.fingerprint !== providerRoute?.fingerprint ||
            thread.id !== target.sessionId || thread.modelProvider !== daemonRoute.id) return void 0;
` + daemon);
  const daemonConfig = '          config: daemonConfig,';
  replace(daemonConfig, daemonConfig + '\n          sourceThread: thread,\n          providerRoute: daemonRoute,');

  // Share all existing alias, model, sandbox, MCP and launch-budget handling.
  const start = `  const channelModels = deps.channelModels ?? {};
  const actualModel = (id) => Object.hasOwn(channelModels, id) ? channelModels[id] : id;
  const prefs = deps.prefs.read();
  const startPrefs = prefs.model === void 0 ? prefs : { ...prefs, model: actualModel(prefs.model) };
  const startOverrides = resolveCodexStartOptions(startPrefs, deps.config, deps.host.sandboxAvailable, deps.host.mcpServers, deps.host.codexExtendedContext, deps.host.codexLaunch);`;
  replace(start, '  const { channelModels, actualModel, prefs, startOverrides } = pocketCodexStartOptions(deps);');
  const open = 'async function openCodexSession(deps) {';
  const helpers = [pocketCodexProvider, pocketCodexVerifyResume, pocketCodexCheckReply, pocketCodexFork]
    .map(fn => fn.toString().replaceAll('\r\n', '\n')).join('\n');
  replace(open, helpers + '\nfunction pocketCodexStartOptions(deps) {\n' + start +
    '\n  return { channelModels, actualModel, prefs, startOverrides };\n}\n' + open);
  const attach = '      detach = hub.attach(deps.target.sessionId, holding);';
  replace(attach, '      pocketCodexVerifyResume(deps);\n' + attach);
  const resume = '        ...deps.target.cwd === void 0 ? {} : { cwd: deps.target.cwd }\n      })) ?? {};';
  replace(resume, '        modelProvider: deps.providerRoute.id,\n' + resume +
    '\n      pocketCodexCheckReply(response, deps.target.sessionId, deps.providerRoute.id);');
  const release = '    detach?.();\n    deps.release();\n    throw new Error(openFailureText';
  replace(release, `    detach?.();
    if (detach && response?.thread?.id === deps.target.sessionId) {
      await hub.call(CLIENT.threadUnsubscribe, { threadId: deps.target.sessionId }, { timeoutMs: 5e3 }).catch(() => {});
    }
    deps.release();
    throw new Error(openFailureText`);
  const failure = '    throw new Error(openFailureText(error, deps.target.kind === "resume" ? deps.target.sessionId : void 0), { cause: error });';
  replace(failure, '    if (error?.code === "codex-provider-mismatch") throw error;\n' + failure);
  const invalid = 'threadId !== void 0 && rpcCode(error) === RPC_ERROR.invalidRequest) return codexText("codex-resume-not-found"';
  replace(invalid, 'threadId !== void 0 && rpcCode(error) === RPC_ERROR.invalidRequest && /not found|does not exist|no rollout found/iu.test(message)) return codexText("codex-resume-not-found"');
  const reconnect = '      void hub.call(CLIENT.threadResume, { threadId, excludeTurns: true, initialTurnsPage: INITIAL_TURNS_PAGE, ...resumeOverrides() }).then(async (answer) => {';
  replace(reconnect, reconnect.replace('threadId, excludeTurns', 'threadId, modelProvider: opened.provider || void 0, excludeTurns'));
  const page = '        const initialPage = rec4(response2.initialTurnsPage);';
  replace(page, '        pocketCodexCheckReply(response2, reconnectingId, opened.provider);\n' + page);
  const backend = '  open: openCodexBackendSession';
  replace(backend, '  forkForCurrentProvider: pocketCodexFork,\n' + backend);
  return source;
}
