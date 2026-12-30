// Shared agent commands. A carrier supplies attachment ownership; commands
// never reconnect, retry an input, or choose another backend.
import { homedir } from 'node:os';
import { join } from 'node:path';
import { BadAnswer } from './asks.js';
import { AgentError } from './hub.js';

const MAX_MESSAGE = 4 * 1024 * 1024;
const TARGET_KINDS = new Set(['create', 'resume']);
const PLACEMENTS = new Set(['turn', 'steer', 'followup', 'now']);
const DECISIONS = new Set(['allow-once', 'allow-always', 'reject']);
const GOAL_ACTIONS = new Set(['set', 'pause', 'resume', 'clear']);
const CONTEXT_DETAILS = new Set(['summary', 'full']);
export const agentString = (value, max = 4096) => (typeof value === 'string' && value.length <= max ? value : undefined);
const str = agentString;
const bad = message => new AgentError('bad-request', message);

/** Agents start as plain processes: no shell expands `~`, so the bridge does. */
const folderOf = cwd => (cwd === '~' ? homedir() : cwd?.startsWith('~/') ? join(homedir(), cwd.slice(2)) : cwd);

function catalogGuard({ catalogScope }) {
  if (catalogScope === undefined) return {};
  if (!str(catalogScope, 128)?.trim()) throw bad('invalid catalog scope');
  return { catalogScope };
}

function sessionMutationOptions({ cwd, instanceId, expectInactive, catalogScope }) {
  if ((cwd !== undefined && !str(cwd)?.trim()) ||
      (instanceId !== undefined && !str(instanceId, 128)?.trim()) ||
      (expectInactive !== undefined && typeof expectInactive !== 'boolean') ||
      (instanceId !== undefined && expectInactive === true)) {
    throw bad('invalid session directory or instance guard');
  }
  return { cwd: folderOf(cwd), instanceId, expectInactive, ...catalogGuard({ catalogScope }) };
}

function targetOf(raw) {
  if (!raw || !TARGET_KINDS.has(raw.kind)) throw bad('target.kind must be create or resume');
  if (raw.kind === 'create') return { kind: 'create', cwd: folderOf(str(raw.cwd)) || homedir() };
  const sessionId = str(raw.sessionId, 512);
  if (!sessionId) throw bad('target.sessionId is required');
  const cwd = folderOf(str(raw.cwd));
  return { kind: 'resume', sessionId, ...(cwd ? { cwd } : {}) };
}

function codexForkTarget(message) {
  const target = targetOf(message.target);
  if (message.backend !== 'codex' || target.kind !== 'resume' || !target.sessionId.trim() ||
      (message.target.cwd !== undefined && !target.cwd?.trim())) throw bad('expected an existing Codex session');
  return target;
}

function decisionOf(raw) {
  if (!raw || !DECISIONS.has(raw.kind)) throw bad('decision.kind must be allow-once, allow-always or reject');
  if (raw.optionId !== undefined && !str(raw.optionId, 512)?.trim()) throw bad('invalid decision.optionId');
  return {
    kind: raw.kind,
    ...(raw.optionId === undefined ? {} : { optionId: raw.optionId }),
    ...(raw.kind === 'reject' && str(raw.message) ? { message: raw.message } : {}),
  };
}

function taskIdOf(message) {
  const taskId = str(message.taskId, 512);
  if (!taskId) throw bad('taskId is required');
  return taskId;
}

function agentIdOf(message) {
  const agentId = str(message.agentId, 512);
  if (!agentId) throw bad('agentId is required');
  return agentId;
}

function serverOf(message) {
  const server = str(message.server, 512);
  if (!server) throw bad('server is required');
  return server;
}

/** An older page: `count` messages before `skipFromStart`, or the backend's own `sourceCursor` (Codex). */
function windowOf(raw) {
  if (raw === undefined) return undefined;
  const { count, skipFromStart, sourceCursor } = raw ?? {};
  if (!Number.isSafeInteger(count) || count < 1 || !Number.isSafeInteger(skipFromStart) || skipFromStart < 0) {
    throw bad('window needs a positive integer count and a non-negative integer skipFromStart');
  }
  if (sourceCursor !== undefined && !str(sourceCursor)) throw bad('window.sourceCursor must be a string');
  return { count, skipFromStart, ...(sourceCursor === undefined ? {} : { sourceCursor }) };
}

/** A reply the channel cannot carry fails here instead of breaking the frame. */
function fitting(message, result, code, what) {
  if (Buffer.byteLength(JSON.stringify({ id: message.id, ok: true, result })) > MAX_MESSAGE) throw new AgentError(code, `${what} exceeds the channel message limit`);
  return result;
}

function cancelTargetOf(raw) {
  if (raw === undefined || raw === null) return undefined;
  const instanceId = str(raw.instanceId, 128);
  if (!instanceId || !Number.isSafeInteger(raw.turnToken) || raw.turnToken < 1) throw bad('target needs instanceId and a positive integer turnToken');
  return { instanceId, turnToken: raw.turnToken };
}

function channelIdOf(message, optional = false) {
  if (optional && message.channelId === undefined) return undefined;
  const id = str(message.channelId, 128);
  if (!id) throw bad('channelId is required');
  return id;
}

/** Default unary snapshot: briefly borrow an attachment and retain no listener. */
export async function agentSnapshot(hub, key) {
  const attach = await hub.prepareAttachment(key, { snapshot: true });
  const { detach, ...view } = attach(() => {});
  detach();
  return view;
}

export function createAgentCommands(hub, {
  verificationSignals = [],
  attach = key => agentSnapshot(hub, key),
  push = () => {},
  catalog = async (backend, { cwd, locale, ...guard }) => ({
    sessions: await hub.sessions(backend, { cwd, locale, ...catalogGuard(guard) }),
  }),
} = {}) {
  return {
    /** `defaults`: agent -> {model?, mode?, effort?}, for sessions agents open for each other. */
    async 'peer-defaults'(message) {
      const { defaults } = message;
      if (!defaults || typeof defaults !== 'object' || Array.isArray(defaults) || Object.keys(defaults).length > 64) throw bad('defaults is required');
      await hub.keepPeerDefaults(defaults);
      return {};
    },
    async 'hive-availability'(message) {
      const { backend, disabled, initial } = message;
      if (initial !== undefined && (!Array.isArray(initial) || initial.length > 64 || initial.some(id => !str(id, 128)))) throw bad('initial must be an array of backend ids');
      if (backend === undefined ? initial === undefined : !str(backend, 128) || typeof disabled !== 'boolean') throw bad('provide backend and disabled, or initial ids');
      await hub.keepHiveAvailability({ backend, disabled, initial });
      return {};
    },
    // Rooms (rooms.js): what they look like is read from their feeds.
    async 'room-open'(message) {
      const text = str(message.text, 100_000), agents = message.agents;
      if (!text?.trim() || !Array.isArray(agents) || agents.length > 16 || agents.some(id => !str(id, 128))) throw bad('text and agents are required');
      const folders = Object.fromEntries(Object.entries(message.folders ?? {}).filter(([host, cwd]) => str(host, 64) && str(cwd)));
      if (message.modes !== undefined && (!message.modes || typeof message.modes !== 'object' || Array.isArray(message.modes))) {
        throw bad('modes must be an object');
      }
      const modes = Object.fromEntries(Object.entries(message.modes ?? {}).filter(([agent, mode]) => str(agent, 128) && str(mode, 128)));
      const first = Array.isArray(message.first) ? message.first.filter(id => agents.includes(id)) : [];
      return { room: await hub.rooms.open({ title: str(message.title, 200)?.trim(), agents, cwd: folderOf(str(message.cwd)) || homedir(), folders, ...(Object.keys(modes).length > 0 ? { modes } : {}), each: message.each === true, first, text }) };
    },
    async 'room-say'(message) {
      const text = str(message.text, 100_000);
      if (!text?.trim()) throw bad('text is required');
      // `files`: [{name, mediaType, data}] with base64 data (room-files.js). An older host does not read them.
      await hub.rooms.say({ room: str(message.room, 64), to: str(message.to, 128), text, ...(message.files === undefined ? {} : { files: message.files }) });
      return {};
    },
    // The bytes of a file said in a room, from the host that kept them.
    async 'room-file'(message) {
      const room = str(message.room, 64), id = str(message.file, 64);
      if (!room || !id) throw bad('room and file are required');
      return fitting(message, await hub.rooms.file({ room, id }), 'too-large', 'file');
    },
    // The bytes of a file a finished task listed as made, from the host where it was made.
    async 'room-made'(message) {
      const room = str(message.room, 64), task = str(message.task, 64), path = str(message.path, 4096);
      if (!room || !task || !path) throw bad('room, task and path are required');
      return fitting(message, await hub.rooms.made({ room, task, path }), 'too-large', 'file');
    },
    async 'room-add'(message) {
      const title = str(message.title, 1000);
      if (!title?.trim()) throw bad('title is required');
      await hub.rooms.add({ room: str(message.room, 64), title: title.trim(), to: str(message.to, 128) });
      return {};
    },
    async 'room-assign'(message) {
      await hub.rooms.assign({ room: str(message.room, 64), task: str(message.task, 64), to: str(message.to, 128) });
      return {};
    },
    async 'room-answer'(message) {
      const text = str(message.text, 100_000);
      if (!text?.trim()) throw bad('text is required');
      await hub.rooms.answer({ room: str(message.room, 64), task: str(message.task, 64), text });
      return {};
    },
    async 'room-stop'(message) {
      await hub.rooms.stop({ room: str(message.room, 64) });
      return {};
    },
    async 'room-seat-mode'(message) {
      const room = str(message.room, 64), seat = str(message.seat, 128), mode = str(message.mode, 128);
      if (!room || !seat || !mode?.trim()) throw bad('room, seat and mode are required');
      await hub.rooms.setSeatMode({ room, seat, mode: mode.trim() });
      return {};
    },
    // What a session waits for the person to decide (asks.js): `ask` is the id the hive showed.
    async 'ask-answer'(message) {
      const key = str(message.key, 1024), ask = str(message.ask, 1024), option = str(message.option, 512), text = str(message.text, 100_000);
      if (!key || !ask) throw bad('key and ask are required');
      try { return await hub.answerAsk(key, ask, { option, text }); } catch (error) { throw error instanceof BadAnswer ? bad(error.message) : error; }
    },
    async 'custom-agents'() {
      return { agents: await hub.customAgents() };
    },
    async 'custom-agent-add'(message) {
      return hub.addCustomAgent(message.agent);
    },
    async 'custom-agent-remove'(message) {
      await hub.removeCustomAgent(str(message.backend, 128) ?? '');
      return {};
    },
    async 'api-keys'(message) {
      return hub.apiKeys(str(message.backend, 128) ?? '');
    },
    async 'api-key-save'(message) {
      const { name, baseUrl, key, model, api } = message;
      return hub.saveApiKey(str(message.backend, 128) ?? '', { name, baseUrl, key, model, api });
    },
    // `keyId`, not `id`: `id` is the channel request's own.
    async 'api-key-use'(message) {
      // null: back to the account sign-in.
      const keyId = message.keyId === null ? null : str(message.keyId, 128);
      if (keyId === undefined) throw bad('keyId must be a key id or null');
      return hub.useApiKey(str(message.backend, 128) ?? '', keyId);
    },
    async 'api-key-remove'(message) {
      return hub.removeApiKey(str(message.backend, 128) ?? '', str(message.keyId, 128) ?? '');
    },
    async 'agy-models'(message) {
      return hub.agyModels({ refresh: message?.refresh === true });
    },
    async 'agy-settings'(message) {
      const { planner, executor, useG1Credits, orchestrator } = message;
      let nextPlanner = planner;
      let nextExecutor = executor;
      if (orchestrator !== undefined) {
        if (!orchestrator || typeof orchestrator !== 'object' || Array.isArray(orchestrator)) {
          throw bad('orchestrator must be an object');
        }
        if (nextPlanner === undefined && orchestrator.planner !== undefined) nextPlanner = orchestrator.planner;
        if (nextExecutor === undefined && orchestrator.executor !== undefined) nextExecutor = orchestrator.executor;
      }
      if (nextPlanner !== undefined && typeof nextPlanner !== 'string') throw bad('planner must be a string');
      if (nextExecutor !== undefined && typeof nextExecutor !== 'string') throw bad('executor must be a string');
      if (useG1Credits !== undefined && typeof useG1Credits !== 'boolean') throw bad('useG1Credits must be a boolean');
      return hub.agySettings({ planner: nextPlanner, executor: nextExecutor, useG1Credits });
    },
    // `channelId`, not `id`: `id` is the channel request's own.
    async channels() {
      return hub.channels();
    },
    async 'channel-save'(message) {
      const {
        name, endpoints, models, key, piProvider, piReasoningModels,
        note, modelSlots, authHeader, headers, extraEnv, transport, fallbackIds,
        dshImport,
      } = message;
      if (message.ref !== undefined) throw bad('ref alone cannot import a credential');
      return hub.saveChannel({
        channelId: channelIdOf(message, true),
        name, endpoints, models, key, piProvider, piReasoningModels,
        note, modelSlots, authHeader, headers, extraEnv, transport, fallbackIds,
        ...(dshImport === undefined ? {} : { dshImport }),
      });
    },
    async 'channel-use'(message) {
      let channelId;
      let on;
      if (message.channelId === null) {
        if (message.on === true) throw bad('channelId is required when on is true');
        if (message.on !== undefined && message.on !== false) throw bad('on must be true or false');
        channelId = null;
        on = false;
      } else {
        channelId = channelIdOf(message);
        if (message.on !== undefined && typeof message.on !== 'boolean') throw bad('on must be true or false');
        on = message.on ?? true;
      }
      if (message.restartLive !== undefined && typeof message.restartLive !== 'boolean') {
        throw bad('restartLive must be a boolean');
      }
      return hub.useChannel(channelId, str(message.backend, 128) ?? '', on, { restartLive: message.restartLive === true });
    },
    async 'channel-remove'(message) {
      return hub.removeChannel(channelIdOf(message));
    },
    async 'channel-models'(message) {
      const { endpoints, key, authHeader, headers } = message;
      return hub.channelModels({ channelId: channelIdOf(message, true), endpoints, key, authHeader, headers });
    },
    async 'channel-test'(message) {
      const { protocol, baseUrl, key, model, authHeader, headers, probe } = message;
      return hub.testChannel({
        channelId: channelIdOf(message, true),
        protocol: protocol === undefined ? undefined : str(protocol, 64),
        baseUrl, key, model, authHeader, headers, probe,
      });
    },
    'gateway-status'() {
      return hub.gatewayStatus();
    },
    async 'channel-dsh'(message) {
      const route = message.route === null ? null : str(message.route, 256);
      if (!route && route !== null) throw bad('route must be a DSH route id or null');
      return hub.channelDsh(channelIdOf(message), route);
    },
    async list(message) {
      return { backends: await hub.list({ locale: message.lang, refresh: message.refresh === true, only: message.only }), live: hub.liveSessions() };
    },
    settings(message) {
      const { idleMinutes, maxLive, codexExtendedContext, codexLaunch } = message;
      if (idleMinutes !== undefined && ![0, 5, 10, 30, 60].includes(idleMinutes)) throw bad('idleMinutes must be 0, 5, 10, 30 or 60');
      if (maxLive !== undefined && (!Number.isInteger(maxLive) || maxLive < 1 || maxLive > 8)) throw bad('maxLive must be an integer from 1 to 8');
      if (codexExtendedContext !== undefined && typeof codexExtendedContext !== 'boolean') throw bad('codexExtendedContext must be a boolean');
      return hub.settings({ idleMinutes, maxLive, codexExtendedContext, codexLaunch });
    },
    async sessions(message) {
      return catalog(str(message.backend, 128) ?? '', {
        cwd: str(message.cwd), locale: message.lang, cached: message.cached === true, ...catalogGuard(message),
      });
    },
    async preview(message) {
      const sessionId = str(message.sessionId, 512);
      if (!sessionId) throw bad('sessionId is required');
      const { limit } = message;
      if (limit !== undefined && !(Number.isInteger(limit) && limit > 0)) throw bad('limit must be a positive integer');
      return hub.preview(str(message.backend, 128) ?? '', sessionId, { cwd: folderOf(str(message.cwd)), limit, ...catalogGuard(message) });
    },
    async install(message) {
      const backend = str(message.backend, 128) ?? '';
      return hub.install(backend, progress => push({ op: 'install-progress', backend, requestId: message.id, ...progress }));
    },
    async 'verify-install'(message) {
      if (message.backend !== 'acp:agy' || message.confirm !== true) throw bad('Antigravity and explicit verification confirmation are required');
      return hub.verifyInstall(message.backend, verificationSignals);
    },
    async uninstall(message) {
      const backend = str(message.backend, 128);
      if (!backend || message.confirm !== true) throw bad('backend and uninstall confirmation are required');
      return hub.uninstall(backend);
    },
    async auth(message) {
      // With a backend: sign that CLI in on the host. With a key: a live session's own sign-in.
      if (message.backend !== undefined) {
        if (!['status', 'login', 'cancel', 'submit', 'logout'].includes(message.action)) throw bad('action must be status, login, cancel, submit or logout');
        if (message.type !== undefined && message.type !== 'oauth' && message.type !== 'api_key') throw bad('type must be oauth or api_key');
        return hub.authBackend(str(message.backend, 128) ?? '', message.action, str(message.loginId, 128), message.force === true, message.code,
          str(message.provider, 128), message.type);
      }
      if (message.action !== 'status' && message.action !== 'login') throw bad('action must be status or login');
      return hub.auth(str(message.key, 1024) ?? '', message.action);
    },
    async open(message) {
      const backendId = str(message.backend, 128);
      if (!backendId) throw bad('backend is required');
      const mode = str(message.mode, 128) || undefined;
      const target = targetOf(message.target);
      if (message.instanceId !== undefined && (target.kind !== 'resume' || !str(message.instanceId, 128)?.trim())) {
        throw bad('invalid session instance');
      }
      const key = await hub.start({ backendId, target, locale: message.lang, ...(mode ? { mode } : {}),
        ...catalogGuard(message), ...(message.instanceId === undefined ? {} : { instanceId: message.instanceId }) });
      return message.feed === true ? hub.view(key) : attach(key);
    },
    // A distinct operation fails closed on Hosts that would ignore new open fields.
    async 'codex-fork-offer'(message) {
      return hub.codexForkOffer(codexForkTarget(message), catalogGuard(message).catalogScope);
    },
    async 'codex-fork'(message) {
      const token = str(message.token, 36);
      if (!token || token.length !== 36) throw bad('confirmation is required');
      return hub.forkCodex(codexForkTarget(message), token, message.lang, catalogGuard(message).catalogScope);
    },
    async 'resume-retired'(message) {
      const backendId = str(message.backend, 128), instanceId = str(message.instanceId, 128);
      const target = targetOf(message.target);
      if (!backendId?.trim() || !instanceId?.trim() || message.feed !== true ||
          target.kind !== 'resume' || !target.sessionId.trim() || !target.cwd?.trim()) {
        throw bad('resume-retired requires backend, instanceId, a resume target with cwd and a feed');
      }
      return hub.resumeRetired({ backendId, instanceId, target, locale: message.lang, ...catalogGuard(message) });
    },
    // `feed`: the client reads the session's feed over its link, so only the rest is answered.
    async attach(message) {
      const key = str(message.key, 1024) ?? '';
      return message.feed === true ? hub.view(key) : attach(key, message.replayChunks === true);
    },
    async close(message) {
      await hub.close(str(message.key, 1024) ?? '', { instanceId: message.instanceId });
      return {};
    },
    async 'close-all'(message) {
      const backend = message.backend === undefined ? undefined : str(message.backend, 128);
      if (message.backend !== undefined && !backend) throw bad('backend must be a nonempty backend id');
      return hub.closeAll(backend);
    },
    async capabilities(message) {
      return hub.capabilities(str(message.key, 1024) ?? '');
    },
    handoff(message) {
      return fitting(message, hub.handoff(str(message.key, 1024) ?? ''), 'handoff-too-large', 'handoff');
    },
    async submit(message) {
      const text = str(message.input?.text, 1024 * 1024);
      const clientMessageId = str(message.input?.clientMessageId, 256);
      if (text === undefined || !clientMessageId) throw bad('input.text and input.clientMessageId are required');
      const placement = PLACEMENTS.has(message.placement) ? message.placement : 'turn';
      const images = message.input.images;
      const input = { text, clientMessageId, ...(images === undefined ? {} : { images }) };
      return hub.submit(str(message.key, 1024) ?? '', input, placement, message.instanceId);
    },
    async cancel(message) {
      return hub.cancel(str(message.key, 1024) ?? '', message.cause === 'interrupt' ? 'interrupt' : 'user', cancelTargetOf(message.target));
    },
    submission(message) {
      const clientMessageId = str(message.clientMessageId, 256);
      if (!clientMessageId) throw bad('clientMessageId is required');
      return hub.submission(str(message.key, 1024) ?? '', clientMessageId, message.instanceId);
    },
    'withdraw-input'(message) {
      const clientMessageId = str(message.clientMessageId, 256);
      const instanceId = str(message.instanceId, 256);
      if (!clientMessageId || !instanceId) throw bad('clientMessageId and instanceId are required');
      return hub.withdrawQueued(str(message.key, 1024) ?? '', instanceId, clientMessageId);
    },
    permission(message) {
      return hub.respondPermission(str(message.key, 1024) ?? '', str(message.requestId, 512) ?? '', decisionOf(message.decision));
    },
    question(message) {
      const answers = message.answers === null ? null : Array.isArray(message.answers?.answers) ? message.answers : undefined;
      if (answers === undefined) throw bad('answers must be { answers: [...] } or null');
      hub.answerQuestion(str(message.key, 1024) ?? '', str(message.requestId, 512) ?? '', answers);
      return {};
    },
    async model(message) {
      const model = str(message.model, 256);
      if (!model) throw bad('model is required');
      return hub.setModel(str(message.key, 1024) ?? '', model);
    },
    async mode(message) {
      const mode = str(message.mode, 256);
      if (!mode) throw bad('mode is required');
      return hub.setMode(str(message.key, 1024) ?? '', mode);
    },
    async effort(message) {
      const effort = message.effort === null ? null : str(message.effort, 256);
      if (effort === undefined || effort === '') throw bad('effort must be a level id or null');
      return (await hub.setEffort(str(message.key, 1024) ?? '', effort)) ?? {};
    },
    async compact(message) {
      await hub.compact(str(message.key, 1024) ?? '');
      return {};
    },
    async init(message) {
      await hub.init(str(message.key, 1024) ?? '');
      return {};
    },
    async context(message) {
      if (message.detail !== undefined && !CONTEXT_DETAILS.has(message.detail)) throw bad('detail must be summary or full');
      return hub.contextUsage(str(message.key, 1024) ?? '', message.detail);
    },
    async 'account-quota'(message) {
      const key = str(message.key, 1024), instanceId = str(message.instanceId, 128);
      if (!key || !instanceId) throw bad('key and instanceId are required');
      if (message.quotaScope !== undefined && !str(message.quotaScope, 128)) throw bad('invalid quota scope');
      return hub.accountQuota(key, instanceId, message.quotaScope);
    },
    async goal(message) {
      if (!GOAL_ACTIONS.has(message.action)) throw bad('action must be set, pause, resume or clear');
      if (message.action !== 'set') {
        await hub.goal(str(message.key, 1024) ?? '', message.action);
        return {};
      }
      const objective = str(message.objective, 64 * 1024);
      if (!objective?.trim()) throw bad('objective is required');
      const { tokenBudget } = message;
      if (tokenBudget !== undefined && !(Number.isSafeInteger(tokenBudget) && tokenBudget > 0)) throw bad('tokenBudget must be a positive integer');
      await hub.goal(str(message.key, 1024) ?? '', 'set', objective, tokenBudget);
      return {};
    },
    async 'subagent-stop'(message) {
      return { stopped: await hub.stopSubagent(str(message.key, 1024) ?? '', agentIdOf(message)) };
    },
    async 'subagent-history'(message) {
      const page = await hub.subagentHistory(str(message.key, 1024) ?? '', agentIdOf(message), windowOf(message.window));
      return fitting(message, page, 'subagent-history-too-large', 'subagent history page');
    },
    async 'mcp-reconnect'(message) {
      await hub.reconnectMcp(str(message.key, 1024) ?? '', serverOf(message));
      return {};
    },
    async 'mcp-toggle'(message) {
      if (typeof message.enabled !== 'boolean') throw bad('enabled must be true or false');
      await hub.toggleMcp(str(message.key, 1024) ?? '', serverOf(message), message.enabled);
      return {};
    },
    async rename(message) {
      const title = str(message.title, 1024);
      if (!title?.trim()) throw bad('title is required');
      await hub.rename(str(message.key, 1024) ?? '', title, message.instanceId);
      return {};
    },
    async 'session-rename'(message) {
      const backend = str(message.backend, 128);
      const sessionId = str(message.sessionId, 512);
      const title = str(message.title, 1024)?.trim();
      if (!backend?.trim() || !sessionId?.trim() || !title || title.length > 200) {
        throw bad('backend, sessionId, and title (1-200 chars) are required');
      }
      return hub.renameSession(backend, sessionId, title, sessionMutationOptions(message));
    },
    async 'session-archive'(message) {
      const backend = str(message.backend, 128);
      const sessionId = str(message.sessionId, 512);
      if (!backend?.trim() || !sessionId?.trim()) throw bad('backend and sessionId are required');
      await hub.archiveSession(backend, sessionId, sessionMutationOptions(message));
      return {};
    },
    async 'session-delete'(message) {
      const backend = str(message.backend, 128);
      const sessionId = str(message.sessionId, 512);
      if (!backend?.trim() || !sessionId?.trim()) throw bad('backend and sessionId are required');
      return hub.deleteSession(backend, sessionId, sessionMutationOptions(message));
    },
    async 'task-stop'(message) {
      return { stopped: await hub.stopTask(str(message.key, 1024) ?? '', taskIdOf(message)) };
    },
    async 'task-output'(message) {
      return { text: await hub.taskOutput(str(message.key, 1024) ?? '', taskIdOf(message)) };
    },
    async account(message) {
      return hub.account(str(message.key, 1024) ?? '');
    },
    async commands(message) {
      return hub.commandInventory(str(message.key, 1024) ?? '');
    },
    async inventory(message) {
      return hub.inventory(str(message.key, 1024) ?? '');
    },
    async 'instruction-file'(message) {
      const path = str(message.path);
      if (!path) throw bad('path is required');
      return hub.instructionFile(str(message.key, 1024) ?? '', path);
    },
    async 'instruction-file-save'(message) {
      const path = str(message.path), text = str(message.text, MAX_MESSAGE);
      if (!path || text === undefined) throw bad('path and text are required');
      return hub.saveInstructionFile(str(message.key, 1024) ?? '', path, text);
    },
    async 'put-file'(message) {
      const name = str(message.name, 1024), data = str(message.data, MAX_MESSAGE);
      if (!name || data === undefined) throw bad('name and data are required');
      const chunk = { name, data, upload: str(message.upload, 64), more: message.more === true };
      return hub.putFile(str(message.key, 1024) ?? '', chunk, message.instanceId);
    },
  };
}

export function agentFailure(error) {
  const code = error instanceof AgentError ||
    (typeof error?.code === 'string' && /^[a-z][a-z0-9-]*$/.test(error.code))
    ? error.code : 'failed';
  return { code, message: String(error?.message ?? error) };
}

export async function runAgentCommand(commands, message) {
  try {
    if (!Object.hasOwn(commands, message?.op)) throw new AgentError('unknown-op', `unknown op ${String(message?.op)}`);
    return { ok: true, result: await commands[message.op](message) };
  } catch (error) {
    return { ok: false, error: agentFailure(error) };
  }
}
