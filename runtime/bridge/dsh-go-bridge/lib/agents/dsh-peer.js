// DSH sessions as peers (peers.js): other agents can ask them, and they get the same
// tools, registered in each session as it is created. A session that is a subagent's,
// or is excluded by the host, is left out.
import { aboutOf, Asks } from './asks.js';
import { PEER_TOOLS } from './peer-tools.js';

const PREFIX = 'dsh/';
const keyOf = session => PREFIX + session.id;
const CALLS = 8;
const textOf = content => (Array.isArray(content) ? content : []).filter(part => part.type === 'text').map(part => part.text).join('');
const FULL = 'danger-full-access';
const BYPASS = 'bypassPermissions';
const MODEL_LIMIT = 1000;
const MODEL_TEXT_LIMIT = 256;

// Permission names are configurable. Never treat a redefined alias as full access.
const fullAccess = presets => {
  const spec = presets.specOf(FULL);
  return spec?.sandbox === FULL && spec.approval === 'never';
};

// The DSH session log survives both a bridge restart and eviction. Preserve a
// previous restrictive choice (notably read-only) when leaving full access.
function restrictedPreset(presets, session) {
  const safe = name => {
    const spec = name && presets.specOf(name);
    return spec?.approval === 'ask' && ['read-only', 'workspace-write'].includes(spec.sandbox);
  };
  const previous = session.snapshotEvents().findLast(e => e.type === 'permission/preset' && safe(e.data.preset));
  if (previous) return previous.data.preset;
  if (safe(presets.defaultPreset)) return presets.defaultPreset;
  const choices = presets.names.filter(safe);
  return choices.find(name => presets.specOf(name).sandbox === 'read-only') ?? choices[0];
}

function switchPreset(presets, session, preset) {
  const response = presets.setPreset({ sessionId: session.id, preset });
  if (response?.currentValue !== preset || presets.current(session) !== preset) {
    throw new Error('DSH did not confirm the requested permission preset');
  }
}

const selectionOf = value => {
  if (!value || typeof value !== 'object') return undefined;
  const { provider, model } = value;
  if (typeof provider !== 'string' || provider === '' || typeof model !== 'string' || model === '') return undefined;
  return {
    provider,
    model,
    ...(typeof value.reasoningEffort === 'string' && value.reasoningEffort !== '' ? { reasoningEffort: value.reasoningEffort } : {}),
  };
};
const modelIdOf = selection => (selection === undefined ? '' : `${selection.provider}/${selection.model}`);

function llmOf(agent) {
  for (const scope of [agent.loopCtx, agent.ctx]) {
    if (!scope) continue;
    try {
      const llm = typeof scope.get === 'function' ? scope.get('llm') : scope.llm;
      if (llm !== undefined && llm !== null) return llm;
    } catch { /* an unready scoped context has no llm yet */ }
  }
  return undefined;
}

async function listModels(llm) {
  if (!llm || typeof llm.listProviders !== 'function' || typeof llm.listModels !== 'function') return [];
  let providers;
  try { providers = llm.listProviders(); } catch { return []; }
  if (!Array.isArray(providers)) return [];
  const entries = [];
  // Provider lookups may involve I/O. Preserve registry order while
  // bounding concurrent work and tolerating unavailable providers.
  const seenModels = new Set();
  const ids = [...new Set(providers.map(p => typeof p === 'string' ? p : p?.id)
    .filter(id => typeof id === 'string' && id.length > 0))];
  const batchSize = 6;
  for (let start = 0; start < ids.length; start += batchSize) {
    const batch = ids.slice(start, start + batchSize);
    const groups = await Promise.all(batch.map(async id => {
      try { return await llm.listModels(id); } catch { return []; }
    }));
    for (const [index, models] of groups.entries()) {
      if (!Array.isArray(models)) continue;
      const providerId = batch[index];
      for (const model of models) {
        const modelId = typeof model === 'string' ? model : model?.id;
        if (typeof modelId !== 'string' || modelId === '') continue;
        const id = `${providerId}/${modelId}`;
        if (id.length > MODEL_TEXT_LIMIT || seenModels.has(id)) continue;
        seenModels.add(id);
        const name = typeof model?.name === 'string' && model.name.trim() !== '' ? model.name.trim() : modelId;
        const description = typeof model?.description === 'string' && model.description.trim() !== '' ? model.description.trim() : undefined;
        entries.push({
          id, provider: providerId, model: modelId,
          option: { id, label: name, ...(description === undefined ? {} : { description }) },
        });
        if (entries.length >= MODEL_LIMIT) return entries;
      }
    }
  }
  return entries;
}

/** `getPeers` may open the hub; `wanted()` says whether there is anybody else to talk to. */
export function mountDshPeer(ctx, { getPeers, wanted, skips = () => false, peerDefaults }) {
  let peers, numbered = 0;
  const asked = new Map(); // session key -> what it waits for the person to decide (asks.js)
  const held = new Map(); // ask id -> { key, kind, settle }
  const calls = new Map(); // session key -> call id -> what that call is about, for what a permission is about
  // The legacy bypass is a bridge preference, never a DSH sandbox preset.
  const bypass = new Set();
  const modeOf = session => {
    try {
      const presets = ctx.get('permissionPresets');
      if (presets?.current(session) === FULL) return fullAccess(presets) ? FULL : undefined;
      return bypass.has(keyOf(session)) ? BYPASS : 'default';
    } catch {
      // An unavailable permission projection must not take down Hive presence.
      return undefined;
    }
  };
  const defaultsOf = () => (typeof peerDefaults === 'function' ? peerDefaults() : peerDefaults);
  const asksOf = key => asked.get(key) ?? asked.set(key, new Asks(() => peers?.asking())).get(key);
  const agents = () => ctx.get('agents'), controller = () => ctx.get('sessionController');
  const liveAgent = key => agents()?.get(key.slice(PREFIX.length));
  const belongs = agent => agent.session?.header?.origin !== 'subagent' && !skips(agent);
  /** A live, accessible DSH agent addressed by `dsh/<session>`; never resolves/resumes a cold session. */
  const sessionAgent = key => {
    if (typeof key !== 'string' || !key.startsWith(PREFIX)) return undefined;
    const id = key.slice(PREFIX.length);
    if (id === '') return undefined;
    const agent = liveAgent(key);
    if (!agent || agent.session?.id !== id || !belongs(agent)) return undefined;
    const model = agent.model;
    return model && typeof model.current === 'function' && typeof model.select === 'function' ? agent : undefined;
  };
  const currentSelection = agent => {
    try { return selectionOf(agent.model.current()); } catch { return undefined; }
  };
  const modelService = agent => {
    const llm = llmOf(agent);
    if (llm !== undefined) return llm;
    try {
      const root = ctx.get?.('llm') ?? ctx.llm;
      return root ?? undefined;
    } catch { return undefined; }
  };

  ctx.on('agent/created', ({ agent }) => {
    if (!belongs(agent) || !wanted()) return;
    agent.ctx.plugin({ name: 'dsh-go-peers', inject: ['tools'], apply(scope) {
      for (const { name, description, inputSchema } of PEER_TOOLS) scope.tools.register({
        name: name === 'peers' ? name : `peers_${name}`, host: 'independent', description, parameters: inputSchema,
        output: { schema: { type: 'string' }, render: (_args, value) => [{ type: 'text', text: value }] },
        isConcurrencySafe: () => false,
        execute: (args, exec) => (peers ??= getPeers()).call(keyOf(exec.agent.session), name, args, exec.signal),
      });
    } });
  });

  // `approval/request` and `user-questions/request` go down a chain of answerers (the clients of the
  // app, then a fallback). This one stands first and passes the request on, so the person's answer
  // here races theirs and either settles it; the chain is not told who won.
  const hold = (name, kind, tell) => ctx.on(name, (request, next) => {
    const { agent, signal } = request;
    if (!agent || !belongs(agent) || signal?.aborted || !(peers || wanted())) return next();
    const key = keyOf(agent.session);
    if (kind === 'permission' && bypass.has(key)) return 'allowed-once';
    const asks = asksOf(key), id = `r${++numbered}`;
    return new Promise((resolve, reject) => {
      const release = () => { held.delete(id); asks.settle(id); signal?.removeEventListener('abort', release); };
      const settle = (done, value) => { release(); done(value); };
      held.set(id, { key, kind, settle: outcome => settle(resolve, outcome) });
      signal?.addEventListener('abort', release, { once: true });
      tell(asks, id, request, key);
      next().then(outcome => settle(resolve, outcome), error => settle(reject, error));
    });
  }, true);
  hold('approval/request', 'permission', (asks, id, { toolName, callId, reason }, key) => asks.permission({
    id, title: toolName ?? 'tool', text: calls.get(key)?.get(callId) ?? reason,
    options: [{ id: 'allowed-once', kind: 'allow-once', label: 'Allow' }, { id: 'rejected', kind: 'reject', label: 'Reject' }],
  }));
  hold('user-questions/request', 'question', (asks, id, { questions }) => asks.question({ requestId: id, questions }));

  ctx.on('session/event', (session, event) => {
    const key = keyOf(session);
    if (event.type === 'tool/call') {
      const known = calls.get(key) ?? calls.set(key, new Map()).get(key);
      known.set(event.data.callId, aboutOf(event.data.arguments ?? ''));
      if (known.size > CALLS) known.delete(known.keys().next().value);
    } else if (event.type === 'turn/end') asked.get(key)?.clear();
    if (event.type === 'permission/preset' || event.type === 'sandbox/mode' || event.type === 'approval/policy') {
      // Changes through /permission supersede any earlier synthetic bypass.
      bypass.delete(key);
      peers?.asking();
    }
    if (!peers?.knows(key)) return;
    peers.alive(key);
    switch (event.type) {
      case 'turn/start': return peers.started(key);
      case 'user/message': return event.data.source?.kind === 'user' && event.data.source.rpcId ? peers.took(key, event.data.source.rpcId) : undefined;
      case 'assistant/message': return peers.said(key, textOf(event.data.message?.content));
      case 'tool/call': return peers.doing(key, event.data.name ?? '', event.data.arguments ?? '');
      case 'todo/write': return peers.planned(key, event.data.todos);
      case 'turn/end': {
        const { kind, failure, error = failure } = event.data.reason ?? {};
        const outcome = kind === 'completed' ? kind : kind === 'aborted' || kind === 'interrupted' ? 'stopped' : 'failed';
        const message = typeof error?.message === 'string' ? error.message.trim() : '';
        return peers.ended(key, outcome, message || error?.code || kind, error);
      }
    }
  });
  ctx.on('agent/status', ({ agent, status }) => { if (status === 'idle') peers?.rested(keyOf(agent.session)); });
  ctx.on('agent/disposed', ({ agent }) => {
    const key = keyOf(agent.session);
    asked.get(key)?.clear();
    asked.delete(key);
    calls.delete(key);
    bypass.delete(key);
    peers?.gone(key);
  });

  const describe = agent => {
    const key = keyOf(agent.session), asks = asked.get(key)?.list() ?? [];
    return { key, agent: 'dsh', label: 'DSH', title: null, cwd: agent.session.header.cwd, busy: agent.status !== 'idle', mode: modeOf(agent.session), ...(asks.length > 0 ? { waiting: true, asks } : {}) };
  };
  const settleBypass = key => {
    for (const entry of [...held.values()]) {
      if (entry.key === key && entry.kind === 'permission') entry.settle('allowed-once');
    }
  };
  const setMode = async (key, mode) => {
    try {
      if (![FULL, BYPASS, 'default'].includes(mode)) throw new Error('unsupported DSH permission mode');
      const id = key.slice(PREFIX.length);
      let agent = liveAgent(key);
      if (!agent) {
        const found = await controller()?.resolveAgent?.(id);
        if (found?.error) throw found.error;
        agent = found?.agent;
      }
      if (!agent || !belongs(agent) || agent.session.id !== id || liveAgent(key) !== agent) {
        throw new Error('DSH session unavailable');
      }
      const { session } = agent;
      const presets = ctx.get('permissionPresets');
      const current = presets?.current(session);
      if (mode === FULL) {
        if (!presets || !fullAccess(presets)) throw new Error('DSH full access preset unavailable');
        if (current !== FULL) {
          const fallback = restrictedPreset(presets, session);
          if (!fallback) throw new Error('DSH has no restricted permission preset to restore');
          try { switchPreset(presets, session, FULL); }
          catch (error) {
            // DSH records the preset before its two knobs. A listener can
            // veto a later write, leaving a partial grant in the session.
            let unchanged = false;
            try { unchanged = presets.current(session) === current; } catch { /* unconfirmed grant */ }
            if (!unchanged) switchPreset(presets, session, fallback);
            throw error;
          }
        }
      } else if (current === FULL) {
        const target = restrictedPreset(presets, session);
        if (!target) throw new Error('DSH has no restricted permission preset');
        switchPreset(presets, session, target);
      }
      if (mode === BYPASS) bypass.add(key);
      else bypass.delete(key);
      if (mode === BYPASS) settleBypass(key);
      peers?.asking();
      return { mode };
    } catch (cause) {
      throw Object.assign(new Error(cause.message, { cause }), { code: 'dsh-mode-failed' });
    }
  };
  const driver = {
    owns: key => key.startsWith(PREFIX),
    agents: async () => (controller() ? [{ id: 'dsh', label: 'DSH, the DeepSeek agent of this host' }] : []),
    // A session that is not loaded is loaded by the prompt it gets.
    open: async (_agent, cwd, sessionId, { mode } = {}) => {
      const key = PREFIX + (sessionId ?? (await controller().create({ cwd })).sessionId);
      const targetMode = mode ?? (!sessionId ? (await defaultsOf()?.of?.('dsh'))?.mode : undefined);
      // Only a new seat with an explicit choice can request full access here.
      // Restored seats read the actual session preset instead of replaying a
      // stale grant after a user has reduced access in a direct conversation.
      if (!sessionId && mode === FULL) await setMode(key, FULL);
      else if (targetMode === BYPASS) {
        bypass.add(key);
        settleBypass(key);
        peers?.asking();
      }
      return key;
    },
    setMode,
    // Pictures go as image parts. A model that cannot take them refuses the prompt: it is sent again as words,
    // which name where the files are.
    deliver: async (key, requestId, text, pictures = []) => {
      const send = content => controller().prompt({ requestId, sessionId: key.slice(PREFIX.length), mode: 'queue', content }, AbortSignal.timeout(60_000));
      const words = { type: 'text', text };
      if (pictures.length === 0) await send([words]);
      else await send([words, ...pictures.map(({ name, mediaType, bytes }) => ({ type: 'image', mediaType, data: bytes.toString('base64'), name }))]).catch(() => send([words]));
      return { accepted: true };
    },
    stop: key => controller().cancel({ sessionId: key.slice(PREFIX.length) }),
    // Model reads/writes use only the live Session's own selection and its scoped LLM registry.
    // No global default save, session resume, create or prompt is issued.
    capabilities: async key => {
      if (typeof key !== 'string' || !key.startsWith(PREFIX)) return undefined;
      const agent = liveAgent(key);
      if (!agent) return undefined;
      if (!sessionAgent(key)) {
        if (!belongs(agent) || agent.session?.id !== key.slice(PREFIX.length)) return undefined;
        return { models: null };
      }
      const entries = await listModels(modelService(agent));
      if (sessionAgent(key) !== agent) return undefined;
      const current = currentSelection(agent);
      return { models: { current: modelIdOf(current), options: entries.map(entry => entry.option) } };
    },
    setModel: async (key, model) => {
      const agent = sessionAgent(key);
      if (!agent) return undefined;
      if (typeof model !== 'string' || model === '') return { kind: 'refused', reason: 'a model id is required' };
      const entries = await listModels(modelService(agent));
      const exact = entries.find(entry => entry.id === model);
      const byModel = exact === undefined ? entries.filter(entry => entry.model === model) : [];
      const entry = exact ?? (byModel.length === 1 ? byModel[0] : undefined);
      if (entry === undefined) {
        return { kind: 'refused', reason: byModel.length > 1 ? 'the model id is available from more than one provider' : 'model is unavailable' };
      }
      if (sessionAgent(key) !== agent) return { kind: 'refused', reason: 'the DSH session changed' };
      const current = currentSelection(agent);
      const selection = current && current.provider === entry.provider && current.model === entry.model
        ? current
        : { provider: entry.provider, model: entry.model };
      const llm = modelService(agent);
      if (typeof llm?.resolveCallConfig === 'function') {
        try { await llm.resolveCallConfig(selection); }
        catch (error) {
          return { kind: 'refused', reason: error instanceof Error && error.message ? error.message.slice(0, 500) : 'model is unavailable' };
        }
      }
      if (sessionAgent(key) !== agent) return { kind: 'refused', reason: 'the DSH session changed' };
      try {
        await agent.model.select(selection);
        return { kind: 'switched' };
      } catch (error) {
        return { kind: 'refused', reason: error instanceof Error && error.message ? error.message.slice(0, 500) : 'model could not be selected' };
      }
    },
    // The person's answer to a request that is still held; one that is gone is nothing to complain about.
    answer: (key, askId, answer) => {
      const taken = asked.get(key)?.answer(askId, answer);
      if (!taken) return { already: true };
      if (taken.option) held.get(taken.id)?.settle(taken.option.id);
      else if (taken.answers) held.get(taken.id)?.settle({ answers: taken.answers });
      return {};
    },
    idle: key => (liveAgent(key)?.status ?? 'idle') === 'idle',
    describe: key => { const agent = liveAgent(key); return agent && describe(agent); },
    sessions: () => (agents()?.list() ?? []).filter(belongs).map(describe),
    read: key => liveAgent(key)?.session.snapshotEvents().flatMap(event => {
      if (event.type === 'user/message' && event.data.source?.kind === 'user') return [{ id: String(event.seq), who: 'asked', text: textOf(event.data.content) }];
      const text = event.type === 'assistant/message' ? textOf(event.data.message?.content) : '';
      return text ? [{ id: String(event.seq), who: 'said', text }] : [];
    }),
  };
  return { driver, use: value => { peers = value; } };
}
