// Project Pi's live SDK events and its saved model context into the same
// transcript. Only public content is copied. Never relay the raw RPC objects.
import { randomUUID } from 'node:crypto';
import { decodeImages, MEDIA_TYPES } from './image-input.js';
import { piFailure } from './pi-process.js';

export const piLimits = Object.freeze({
  mediaTypes: [...MEDIA_TYPES], maxImagesPerMessage: 8, maxImageBytes: 2097152,
  maxMessageImageBytes: 2097152, maxImageDimension: 8000, maxImagePixels: 64000000,
});

const blocks = content => Array.isArray(content) ? content : typeof content === 'string' ? [{ type: 'text', text: content }] : [];
const plain = value => typeof value === 'string' ? value : '';
const joined = content => blocks(content).filter(part => part?.type === 'text').map(part => plain(part.text)).join('\n');
const timeOf = message => Number.isSafeInteger(message?.timestamp) ? message.timestamp : Date.now();
const completed = { kind: 'completed' };
const aborted = { kind: 'aborted' };

function clipped(value, max = 65536) {
  if (Buffer.byteLength(value) <= max) return value;
  const bytes = Buffer.from(value);
  let offset = bytes.length - max + 4;
  while ((bytes[offset] & 0xc0) === 0x80) offset++;
  return '…\n' + bytes.toString('utf8', offset);
}

function terminal(result, failed) {
  const info = result.structuredContent ?? result.details;
  const text = joined(result.content);
  const footer = failed && /\n\nCommand exited with code (\d+)\s*$/.exec(text);
  const output = typeof info?.output === 'string' ? info.output : footer ? text.slice(0, footer.index) : text;
  const code = info?.exit_code ?? info?.exitCode ?? (footer ? Number(footer[1]) : failed ? undefined : 0);
  return {
    card: 'terminal', category: 'exec', displayKey: 'tool-name-bash',
    output: clipped(output), ...(Number.isInteger(code) ? { exitCode: code } : {}),
    ...(info?.truncated ? { truncated: true } : {}),
  };
}

export class PiTranscript {
  #emit;
  #id;
  #zh;
  #turn = 0;
  #seq = 0;
  #step = 0;
  #inStep = false;
  #attempt;
  #tools = new Map();
  #imageBytes = 0;
  #reason;
  #inputEcho = false;
  #time = 0;

  constructor(id, zh, emit) {
    this.#id = id;
    this.#zh = zh;
    this.#emit = emit;
  }

  get active() { return this.#reason !== undefined; }

  #media(content) {
    const images = [];
    let omitted = false, size = 0;
    for (const block of blocks(content)) {
      if (block?.type !== 'image') continue;
      try {
        if (images.length >= piLimits.maxImagesPerMessage || this.#imageBytes >= 16 * 1024 * 1024) throw RangeError();
        const [{ bytes, ...info }] = decodeImages([{ mediaType: block.mimeType, base64: block.data }], piLimits);
        size += bytes.length;
        if (size > piLimits.maxMessageImageBytes) throw RangeError();
        this.#imageBytes += bytes.length;
        images.push({ ...info, id: randomUUID(), read: async () => bytes });
      } catch { omitted = true; }
    }
    if (omitted) this.info(this.#zh ? '部分图片过大或格式不受支持，已保留其余内容。' : 'Some images were too large or unsupported.');
    return images.length ? { images } : {};
  }

  info(text) { if (text) this.#emit({ type: 'notice', level: 'info', text: clipped(text, 8192) }); }

  #start(id, time) {
    this.#turn++;
    this.#time = time;
    this.#step = 0;
    this.#tools.clear();
    this.#reason = completed;
    this.#emit({ type: 'turn.start', turn: this.#turn, origin: 'user', userMessageId: id, time });
  }

  begin(id, text, time = Date.now(), media = {}) {
    this.#start(id, time);
    this.#inputEcho = true;
    this.#emit({
      type: 'user.message', id, anchor: this.#id + '#' + this.#turn, seq: ++this.#seq, turn: this.#turn,
      time, source: 'user', text, blocks: [{ type: 'text', text }], ...media,
    });
  }

  #next() {
    if (!this.#inStep) {
      this.#inStep = true;
      this.#emit({ type: 'step.start', turn: this.#turn, step: ++this.#step });
    }
    return { turn: this.#turn, step: this.#step };
  }

  #attemptId() {
    const step = this.#next();
    if (!this.#attempt) {
      this.#attempt = this.#id + '#' + step.turn + '.' + step.step + '.' + this.#seq;
      this.#emit({ type: 'assistant.attempt.start', attemptId: this.#attempt, ...step });
    }
    return this.#attempt;
  }

  #endAttempt(outcome) {
    if (this.#attempt) this.#emit({ type: 'assistant.attempt.end', attemptId: this.#attempt, outcome });
    this.#attempt = undefined;
  }

  #endStep() {
    this.#endAttempt('discarded');
    if (this.#inStep) this.#emit({ type: 'step.end', turn: this.#turn, step: this.#step });
    this.#inStep = false;
  }

  end(reason, time = Date.now()) {
    if (!this.active) return;
    for (const tool of this.#tools.values()) {
      if (!tool.done) this.#result(tool, { content: tool.output }, true, time);
    }
    this.#endStep();
    const final = reason ?? this.#reason;
    this.#reason = undefined;
    this.#tools.clear();
    this.#emit({ type: 'turn.end', turn: this.#turn, reason: final, time });
  }

  #tool(rawId, rawName, args, time) {
    if (!rawId || typeof rawId !== 'string') return;
    const prev = this.#tools.get(rawId);
    if (prev && !prev.done) return prev;
    const name = plain(rawName) || 'tool';
    const bash = name === 'bash' || name === 'Bash';
    const command = bash ? plain(args?.command) : '';
    // A few OpenAI-compatible endpoints reuse call IDs across responses.
    const step = this.#next();
    const callId = 'pi-' + this.#turn + '-' + (this.#seq + 1);
    const tool = { callId, command, bash, ...step, output: '' };
    this.#tools.set(rawId, tool);
    let argsJson = JSON.stringify(args ?? {});
    if (Buffer.byteLength(argsJson) > 65536) argsJson = '{}';
    this.#emit({ type: 'tool.call', seq: ++this.#seq, ...step, time, callId, name: bash ? 'Bash' : name, argsJson,
      ...(bash ? { presentation: { card: 'terminal', title: command, command, category: 'exec', displayKey: 'tool-name-bash' } } : {}) });
    return tool;
  }

  #result(tool, result, failed, time) {
    if (!tool || tool.done) return;
    tool.done = true;
    const presentation = tool.bash ? { ...terminal(result, failed), title: tool.command } : undefined;
    const text = presentation?.output ?? clipped(joined(result.content));
    this.#emit({
      type: 'tool.result', turn: tool.turn, step: tool.step, seq: ++this.#seq, time, callId: tool.callId,
      isError: failed, text, content: [{ type: 'text', text }], ...(failed ? { errorText: text } : {}),
      ...(presentation ? { presentation } : {}), ...this.#media(result.content),
    });
  }

  #assistant(message, time) {
    const parts = blocks(message.content);
    const visible = [];
    for (const part of parts) {
      if (part?.type === 'text' && plain(part.text)) visible.push({ type: 'text', text: part.text });
      if (part?.type === 'thinking' && !part.redacted && plain(part.thinking)) visible.push({ type: 'reasoning', text: part.thinking });
    }
    const media = this.#media(parts);
    if (visible.length || media.images) {
      const attemptId = this.#attemptId();
      const model = message.provider && message.model ? message.provider + '/' + message.model : undefined;
      this.#emit({ type: 'assistant.message', ...this.#next(), seq: ++this.#seq, attemptId, anchor: attemptId,
        time, blocks: visible, canonical: true, model, interrupted: message.stopReason === 'aborted', ...media });
      this.#endAttempt('committed');
    } else this.#endAttempt('discarded');
    for (const item of parts) if (item?.type === 'toolCall') this.#tool(item.id, item.name, item.arguments, time);
    this.#reason = message.stopReason === 'aborted' ? aborted
      : message.stopReason === 'error' ? { kind: 'error', message: piFailure(message.errorMessage).message }
      : message.stopReason === 'length' ? { kind: 'other', label: 'max-tokens' } : completed;
  }

  #message(message, replay) {
    if (!message?.role) return;
    const time = timeOf(message);
    if (message.role === 'user') {
      if (!replay && this.#inputEcho) { this.#inputEcho = false; return; }
      if (replay) this.end(undefined, this.#time);
      const id = 'pi-history-' + (this.#seq + 1);
      const text = joined(message.content);
      if (!this.active) this.begin(id, text, time, this.#media(message.content));
      else this.#emit({ type: 'user.message', id, seq: ++this.#seq, turn: this.#turn, time, source: 'user', text, ...this.#media(message.content) });
      this.#inputEcho = false;
    } else if (message.role === 'assistant') {
      if (!this.active) this.#start(undefined, time);
      if (replay) this.#endStep();
      this.#assistant(message, time);
    } else if (message.role === 'toolResult') {
      const tool = this.#tools.get(message.toolCallId);
      this.#result(tool, message, message.isError === true, time);
    } else if (message.role === 'bashExecution') {
      if (!this.active) this.#start(undefined, time);
      const tool = this.#tool('shell-' + this.#seq, 'bash', { command: message.command }, time);
      this.#result(tool, { content: message.output, details: message }, !!message.cancelled || !!message.exitCode, time);
    } else if (message.role === 'compactionSummary' || message.role === 'branchSummary') {
      this.info(this.#zh ? '这里从 Pi 保留的上下文继续。' : 'Continuing from the context retained by Pi.');
    } else if (message.role === 'custom' && message.display === true) this.info(joined(message.content));
    this.#time = time;
  }

  replay(messages) {
    for (const message of messages) this.#message(message, true);
    this.end(undefined, this.#time);
  }

  accept(event) {
    if (!this.active) return;
    const now = Date.now();
    switch (event.type) {
      case 'message_update': {
        const data = event.assistantMessageEvent;
        const kind = data?.type === 'text_delta' ? 'text' : data?.type === 'thinking_delta' ? 'reasoning' : null;
        if (kind && plain(data.delta)) this.#emit({ type: 'assistant.delta', ...this.#next(),
          attemptId: this.#attemptId(), index: data.contentIndex, time: now, delta: { kind, text: data.delta } });
        break;
      }
      case 'message_end': this.#message(event.message, false); break;
      case 'tool_execution_start': this.#tool(event.toolCallId, event.toolName, event.args, now); break;
      case 'tool_execution_update': {
        const tool = this.#tools.get(event.toolCallId);
        const snapshot = joined(event.partialResult?.content);
        if (tool && !tool.done && snapshot && snapshot.startsWith(tool.output) && snapshot.length > tool.output.length) {
          const text = snapshot.slice(tool.output.length);
          tool.output = snapshot;
          this.#emit({ type: 'tool.output', callId: tool.callId, text: clipped(text), time: now });
        }
        break;
      }
      case 'tool_execution_end':
        this.#result(this.#tools.get(event.toolCallId), event.result ?? {}, event.isError === true || event.result?.isError === true, now);
        break;
      case 'turn_end': this.#endStep(); break;
    }
  }
}
