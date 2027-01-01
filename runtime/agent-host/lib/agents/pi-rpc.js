// An opt-in transport for the existing Pi identity. It shares the host's
// channel policy, exact receipts and withdrawable outbox with the ACP adapter.
// A live conversation keeps the process it was opened with.
import { AgentError } from './errors.js';
import { MAX_FRAME, PiProcess, detectPi } from './pi-process.js';
import { confirmPiSession, listPiSessions, resolvePiSession } from './pi-history.js';
import { PiTranscript, piLimits } from './pi-transcript.js';
import { PiDialogs } from './pi-dialogs.js';

const ID = 'acp:pi';
const required = () => new AgentError('pi-rpc-version', 'Pi RPC is unavailable. Update Pi or choose ACP in Pi settings.');
const busy = () => new AgentError('agent-in-use', 'Finish the current Pi request before changing its settings.');
const modelKey = model => model?.provider && model?.id ? model.provider + '/' + model.id : '';
const aborted = { kind: 'aborted' };
const label = id => ({ id, label: id });
const errorReason = error => ({ kind: 'error', ...(error instanceof AgentError ? { code: error.code } : {}), message: error instanceof AgentError ? error.message : 'Pi could not finish this request.' });

function localCommands(zh) {
  return [
    { name: 'compact', description: zh ? '压缩对话上下文' : 'Compact the current context', argumentHint: 'optional custom instructions' },
    { name: 'session', description: zh ? '查看本次对话用量' : 'Show session usage' },
    { name: 'name', description: zh ? '重命名当前对话' : 'Rename this conversation', argumentHint: '<name>' },
    { name: 'autocompact', description: zh ? '自动压缩上下文' : 'Automatic context compaction', argumentHint: 'on|off|toggle' },
  ];
}

export function createPiBackend(executable) {
  return {
    id: ID, descriptor: { label: 'Pi' }, transport: 'rpc',
    detect: async () => detectPi(executable()),
    catalog: { list: listPiSessions },
    async open(target, host) {
      const saved = target.kind === 'resume' ? target.piSession ?? await resolvePiSession(target) : undefined;
      const session = new PiSession(executable(), host, target.cwd ?? saved?.cwd ?? host.cwd, saved?.file);
      try {
        await session.start(target, saved);
        return session;
      } catch (error) {
        await session.dispose().catch(() => {});
        throw session.startFailure ?? error;
      }
    },
  };
}

class PiSession {
  #proc;
  #log;
  #dialogs;
  #zh;
  #history = [];
  #events = [];
  #bytes = 0;
  #checking = false;
  #file;
  #listener;
  #current = '';
  #effort;
  #levels = [];
  #active;
  #configuring = false;
  #disposed = false;
  #failure;
  #title;
  #infoRevision = 0;

  constructor(file, host, cwd, saved) {
    this.cwd = cwd;
    this.#zh = host.locale() === 'zh';
    this.#proc = new PiProcess(file, cwd, saved, (event, size) => this.#queueEvent(event, size), error => this.#exited(error));
    this.#dialogs = new PiDialogs(this.#proc, this.#zh, event => this.#emit(event));
    this.capabilities = {
      questions: {
        respond: (id, answer) => this.#dialogs.respond(id, answer),
        cancel: id => this.#dialogs.respond(id, null),
      },
      images: { limits: piLimits },
      models: {
        current: () => ({ model: this.#current }),
        list: () => this.#models(),
        set: ({ model }) => this.#change(() => this.#switchModel(model)),
      },
      effort: {
        current: () => this.#effort,
        levels: () => this.#levels.map(label),
        set: level => this.#change(() => this.#switchEffort(level)),
      },
      commands: { list: () => this.#commands() },
      rename: { rename: name => this.#change(() => this.#rename(name)) },
      context: { usage: () => this.#usage() },
    };
  }

  get startFailure() { return this.#failure; }

  get status() {
    return this.#disposed ? 'disposed' : this.#failure ? 'running' : this.#dialogs.active ? 'requires-action' : this.#active ? 'running' : 'idle';
  }

  #emit(event) {
    if (this.#listener) this.#listener([event]);
    else this.#history.push(event);
  }

  subscribe(listener) {
    this.#listener = listener;
    return () => { this.#listener = undefined; };
  }

  async history() {
    await this.#state();
    const events = this.#history;
    this.#history = [];
    return events;
  }

  async start(target, saved) {
    const state = await this.#proc.call('get_state', {}, 30000);
    if (!state || typeof state.sessionId !== 'string' || !state.sessionId || state.sessionId.length > 512 ||
        /[/\\\u0000-\u001f]/.test(state.sessionId) || state.isStreaming || state.isCompacting) throw required();
    if (saved) await confirmPiSession(target, saved, state);
    this.#file = state.sessionFile;
    this.ref = { backendId: ID, sessionId: state.sessionId };
    this.#title = state.sessionName;
    this.#log = new PiTranscript(state.sessionId, this.#zh, event => this.#emit(event));
    // get_messages is the CLI's current projection. get_entries also contains
    // other branches, private extension entries and replaced context.
    const [levels, history, commands] = await Promise.all([
      this.#proc.call('get_available_thinking_levels'),
      saved ? this.#proc.call('get_messages', {}, 30000) : undefined,
      this.#proc.call('get_commands'),
    ]);
    await this.#state();
    if (!Array.isArray(commands?.commands)) throw required();
    if (saved && !Array.isArray(history?.messages)) throw required();
    this.#emit({ type: 'session.ready', sessionId: state.sessionId, cwd: this.cwd,
      ...(this.#title ? { title: this.#title } : {}), model: modelKey(state.model) });
    if (saved) this.#log.replay(history.messages);
    this.#apply(state, levels);
  }

  #fatal(error) {
    this.#proc.dispose(true).catch(() => {});
    this.#exited(error);
    // Concurrent probes rejected during shutdown share the original cause.
    return this.#failure ?? error;
  }

  async #state() {
    if (this.#disposed) throw this.#failure ?? required();
    const state = await this.#proc.call('get_state').catch(error => { throw this.#fatal(error); });
    if (this.#disposed) throw this.#failure ?? required();
    if (state?.sessionId !== this.ref.sessionId || (this.#file && state.sessionFile !== this.#file)) {
      throw this.#fatal(new AgentError('session-changed', 'Pi switched sessions. Reopen the conversation.'));
    }
    this.#file ??= state.sessionFile;
    return state;
  }

  async #checked(command, fields, timeout) {
    await this.#state();
    try {
      return await this.#proc.call(command, fields, timeout);
    } catch (error) {
      if (error.code === 'pi-rpc-version' || error.code === 'pi-rpc-timeout') throw this.#fatal(error);
      throw error;
    } finally {
      if (!this.#disposed) await this.#state();
    }
  }

  #apply(state, levels) {
    if (!Array.isArray(levels?.levels)) throw this.#fatal(required());
    const old = this.#current;
    this.#current = modelKey(state.model);
    this.#levels = [...new Set(levels.levels.filter(item => typeof item === 'string' && item))];
    const effort = state.thinkingLevel;
    if (this.#current !== old) this.#emit({ type: 'model.changed', model: this.#current });
    if (effort !== this.#effort || old !== this.#current) {
      this.#effort = effort;
      if (effort) this.#emit({ type: 'effort.changed', effort });
    }
  }

  async #sync() {
    await this.#state();
    const levels = await this.#proc.call('get_available_thinking_levels').catch(error => { throw this.#fatal(error); });
    const state = await this.#state();
    this.#apply(state, levels);
    if (state.sessionName && state.sessionName !== this.#title) {
      this.#title = state.sessionName;
      this.#emit({ type: 'session.title', title: this.#title, source: 'user' });
    }
    return state;
  }

  async #models() {
    const models = (await this.#checked('get_available_models'))?.models;
    if (!Array.isArray(models)) throw this.#fatal(required());
    const choices = new Map();
    for (const row of models) {
      const id = modelKey(row);
      if (id && row.provider.indexOf('/') === -1) choices.set(id, { id, label: row.provider + '/' + (row.name || row.id) });
    }
    return [...choices.values()];
  }

  async #change(change) {
    if (this.status !== 'idle' || this.#configuring) throw busy();
    this.#configuring = true;
    try { return await change(); }
    finally { this.#configuring = false; }
  }

  async #switchModel(id) {
    if (!(await this.#models()).some(row => row.id === id)) return { kind: 'refused', reason: 'Pi model is unavailable.' };
    // Model IDs themselves can contain slashes.
    const slash = id.indexOf('/');
    await this.#checked('set_model', { provider: id.slice(0, slash), modelId: id.slice(slash + 1) });
    await this.#sync();
    return this.#current === id ? { kind: 'switched' } : { kind: 'refused', reason: 'Pi did not confirm the model.' };
  }

  async #switchEffort(level) {
    if (!this.#levels.includes(level)) throw new AgentError('effort-unavailable', 'This Pi model does not offer that thinking level.');
    await this.#checked('set_thinking_level', { level });
    await this.#sync();
    if (this.#effort !== level) throw new AgentError('effort-unavailable', 'Pi did not confirm the selected thinking level.');
  }

  async #rename(name) {
    await this.#checked('set_session_name', { name });
    const state = await this.#sync();
    if (state.sessionName !== name.trim()) throw new AgentError('session-changed', 'Pi did not confirm the new name.');
  }

  async #usage() {
    const data = await this.#checked('get_session_stats');
    const { tokens, contextWindow } = data?.contextUsage ?? {};
    if (!Number.isFinite(tokens) || !Number.isFinite(contextWindow)) throw new AgentError('unsupported', 'Pi has no context estimate.');
    return { used: tokens, max: contextWindow };
  }

  async #commands() {
    const commands = localCommands(this.#zh);
    const result = await this.#checked('get_commands');
    if (!Array.isArray(result?.commands)) throw this.#fatal(required());
    for (const item of result?.commands ?? []) {
      if (!item?.name || commands.some(row => row.name === item.name)) continue;
      commands.push({ name: item.name, description: item.description, argumentHint: 'optional arguments' });
    }
    return commands;
  }

  async submit(input) {
    if (this.status !== 'idle' || this.#configuring) return { accepted: false, dropped: true, reason: 'Pi is busy.' };
    const work = this.#active = { id: input.clientMessageId };
    let images;
    try {
      if (input.images?.length) images = await Promise.all(input.images.map(async ref => ({
        type: 'image', data: (await ref.read()).toString('base64'), mimeType: ref.mediaType,
      })));
    } catch {
      if (this.#active === work) this.#active = undefined;
      return { accepted: false, dropped: true, reason: 'Pi could not read the selected image.' };
    }
    if (this.#disposed) return { accepted: false, dropped: true, reason: 'Pi disconnected.' };
    if (work !== this.#active || work.cancelled) return { accepted: false, dropped: true, reason: 'Cancelled.' };
    this.#log.begin(input.clientMessageId, input.text);
    this.#emit({ type: 'session.status', status: 'running' });
    // The host owns this input now. An extension dialog can precede Pi's
    // preflight response; allow its UI to run without waiting on submit().
    work.run = this.#run(work, input.text, images);
    work.run.catch(error => {
      if (work !== this.#active) return;
      if (['pi-rpc-timeout', 'pi-rpc-version', 'pi-rpc-disconnected'].includes(error.code)) this.#fatal(error);
      else if (!work.cancelled) this.#finish(work, errorReason(error));
    });
    return { accepted: true };
  }

  async #run(work, message, images) {
    await this.#state();
    if (work.cancelled || work !== this.#active) return;
    const slash = !images && /^\/([a-z-]+)(?:\s+([\s\S]*))?$/i.exec(message.trim());
    if (slash && localCommands(this.#zh).some(command => command.name === slash[1])) {
      await this.#local(slash[1], slash[2]?.trim(), work);
      if (!work.cancelled) this.#finish(work);
      return;
    }
    work.pending = true;
    const reply = await this.#proc.call('prompt', { message, ...(images ? { images } : {}) }, 300000);
    work.pending = false;
    if (!['handled', 'started', 'queued'].includes(reply?.disposition)) throw this.#fatal(required());
    if (work !== this.#active) return;
    if (work.cancelled && reply.disposition !== 'handled') {
      // An abort issued before preflight completed cannot cover this run.
      throw this.#fatal(new AgentError('cancel-result-unknown', 'Pi did not confirm cancellation.'));
    }
    await this.#state();
    if (reply.disposition === 'handled') await this.#sync();
    if (!work.cancelled && (reply.disposition === 'handled' || work.settled)) this.#finish(work, work.reason);
  }

  async #local(name, arg, work) {
    const say = text => { if (work === this.#active) this.#log.info(text); };
    if (name === 'name') {
      if (!arg) return say(this.#zh ? '请在 /name 后输入会话名。' : 'Add a title after /name.');
      await this.#rename(arg);
      return;
    }
    if (name === 'session') {
      const stats = await this.#checked('get_session_stats');
      const tokens = stats?.tokens?.total ?? 0;
      say(this.#zh ? '当前对话共 ' + stats.totalMessages + ' 条消息，已用 ' + tokens + ' 个 token。'
        : stats.totalMessages + ' messages · ' + tokens + ' tokens');
      return;
    }
    if (name === 'autocompact') {
      const before = await this.#state();
      if (arg === 'toggle' || arg === 'on' || arg === 'off') {
        await this.#checked('set_auto_compaction', { enabled: arg === 'toggle' ? !before.autoCompactionEnabled : arg === 'on' });
      }
      const { autoCompactionEnabled } = await this.#state();
      say(this.#zh ? (autoCompactionEnabled ? '自动压缩已开启。' : '自动压缩已关闭。')
        : (autoCompactionEnabled ? 'Auto-compaction is on.' : 'Auto-compaction is off.'));
      return;
    }
    try {
      await this.#checked('compact', arg ? { customInstructions: arg } : {}, 300000);
      say(this.#zh ? '已压缩上下文。' : 'Context compacted.');
    } catch (error) {
      if (error.code !== 'pi-no-compaction') throw error;
      say(this.#zh ? '还没有可压缩的内容。' : 'Nothing to compact yet.');
    }
  }

  #queueEvent(event, size) {
    if (this.#disposed) return;
    if (['session_switch', 'session_switched', 'session_changed'].includes(event.type) ||
        (this.ref && event.sessionId && event.sessionId !== this.ref.sessionId)) {
      this.#fatal(new AgentError('session-changed', 'Pi switched sessions. Reopen the conversation.'));
      return;
    }
    if (!this.ref) return this.#onEvent(event);
    if (this.#active?.cancelled && event.type === 'extension_ui_request') {
      // Do not block Pi's abort on another state round trip.
      if (['input', 'select', 'confirm', 'editor'].includes(event.method)) this.#proc.respond(event.id, { cancelled: true });
      return;
    }
    if (!this.#active && event.type !== 'extension_ui_request') return;
    this.#bytes += size;
    if (this.#bytes > MAX_FRAME || this.#events.length >= 8192) {
      this.#fatal(new AgentError('pi-rpc-too-large', 'Pi returned too much pending data.'));
      return;
    }
    this.#events.push({ event, work: this.#active });
    if (!this.#checking) this.#flush().catch(error => this.#fatal(error));
  }

  async #flush() {
    this.#checking = true;
    // Only release events that preceded the identity probe. Later arrivals
    // need their own check, even if the first response is still in flight.
    while (this.#events.length && !this.#disposed) {
      const batch = this.#events;
      this.#events = [];
      this.#bytes = 0;
      await this.#state();
      for (const { event, work } of batch) {
        if (work === this.#active && !this.#disposed) this.#onEvent(event);
      }
    }
    this.#checking = false;
  }

  #onEvent(event) {
    if (this.#disposed) return;
    if (event.type === 'extension_ui_request') {
      const dialog = ['select', 'confirm', 'editor', 'input'].includes(event.method);
      if (dialog && this.#active?.cancelled) {
        // One extension may ask again before the first cancellation settles.
        // Pi's abort waits for before_agent_start to exit, so decline every
        // remaining question for that turn rather than stranding the process.
        this.#proc.respond(event.id, { cancelled: true });
      } else if (!this.#log && dialog) {
        // Pi waits for session_start extensions *before* it reads stdin.
        this.#exited(new AgentError('pi-rpc-startup', 'A Pi extension requires input before RPC can start. Open Pi in the terminal to finish setup.'));
        this.#proc.dispose().catch(() => {});
      } else this.#dialogs.open(event);
      return;
    }
    const work = this.#active;
    if (!work) return;
    if (event.type === 'agent_settled') {
      work.settled = true;
      work.reason = event.aborted ? aborted : undefined;
      if (!work.pending && !work.cancelled) this.#finish(work, work.reason);
      return;
    }
    this.#log.accept(event);
  }

  #finish(work, reason) {
    if (!work || this.#active !== work) return;
    this.#dialogs.clear();
    this.#log.end(this.#failure ? reason : work.cancelled ? aborted : reason);
    this.#active = undefined;
    if (this.#disposed || this.#failure) return;
    this.#emit({ type: 'session.status', status: 'idle' });
    const revision = ++this.#infoRevision;
    this.#usage().then(usage => {
      if (!this.#disposed && !this.#active && revision === this.#infoRevision) this.#emit({ type: 'context.usage', ...usage });
    }).catch(() => {});
  }

  async cancel() {
    const work = this.#active;
    if (!work) return { outcome: 'skipped', reason: 'target-no-longer-active' };
    work.cancelled = true;
    const abort = this.#proc.call('abort', {}, 7500);
    this.#dialogs.clear();
    let timer;
    try {
      await Promise.race([
        Promise.all([abort, work.run]),
        new Promise((_, reject) => {
          timer = setTimeout(() => reject(new AgentError('cancel-result-unknown', 'Pi did not confirm cancellation.')), 7500);
        }),
      ]);
      if (this.#disposed) throw this.#failure;
      this.#finish(work, aborted);
      return { outcome: 'confirmed' };
    } catch {
      const error = new AgentError('cancel-result-unknown', 'Pi did not confirm cancellation.');
      this.#fatal(error);
      await this.#proc.dispose().catch(() => {});
      return { outcome: 'unknown', error: { code: error.code, message: error.message } };
    } finally { clearTimeout(timer); }
  }

  #exited(error) {
    if (this.#disposed) return;
    this.#failure = error;
    this.#events = [];
    this.#history = [];
    this.#dialogs.clear();
    this.#finish(this.#active, errorReason(error));
    this.#disposed = true;
    this.#emit({ type: 'session.status', status: 'disposed', error: errorReason(error) });
  }

  async dispose() {
    this.#disposed = true;
    this.#events = [];
    if (this.#active) this.#proc.call('abort', {}, 1000).catch(() => {});
    this.#dialogs.clear();
    await this.#proc.dispose();
  }
}
