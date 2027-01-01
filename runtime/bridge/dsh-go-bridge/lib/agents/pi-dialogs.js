// An extension UI dialog asks a question, even in a session whose tool
// permissions are bypassed. Never synthesize an allow or remember an answer.
import { randomUUID } from 'node:crypto';
import { AgentError } from './errors.js';

const words = value => typeof value === 'string' ? value.slice(0, 16384) : '';
const bad = () => new AgentError('bad-request', 'The reply does not match this Pi question.');

export class PiDialogs {
  #pending = new Map();
  #process;
  #emit;
  #zh;

  constructor(proc, zh, emit) {
    this.#process = proc;
    this.#zh = zh;
    this.#emit = emit;
  }

  get active() { return this.#pending.size > 0; }

  open(event) {
    const { id, method } = event;
    if (typeof id !== 'string' || !id) return;
    if (method === 'notify') {
      const text = words(event.message);
      if (text) this.#emit({ type: 'notice', level: ['error', 'warning'].includes(event.notifyType) ? event.notifyType : 'info', text });
      return;
    }
    if (!['input', 'editor', 'confirm', 'select'].includes(method)) return;
    const labels = method === 'confirm' ? (this.#zh ? ['确认', '取消'] : ['Confirm', 'Cancel'])
      : method === 'select' ? event.options : [];
    if (this.#pending.size >= 8 || !Array.isArray(labels) || (method === 'select' && !labels.length)
        || labels.length > 256 || labels.some(label => typeof label !== 'string' || !label.trim() || label.length > 2048)) {
      this.#process.respond(id, { cancelled: true });
      this.#emit({ type: 'notice', level: 'warning', text: this.#zh ? 'Pi 扩展的问题无法显示，已取消。' : 'The Pi extension dialog could not be shown and was cancelled.' });
      return;
    }
    const requestId = randomUUID();
    const pending = { method, id, labels };
    this.#pending.set(requestId, pending);
    if (Number.isFinite(event.timeout) && event.timeout > 0 && event.timeout <= 2147483647) {
      pending.timer = setTimeout(() => this.#settle(requestId), event.timeout);
      pending.timer.unref?.();
    }
    const question = words(event.title) || (this.#zh ? 'Pi 扩展' : 'Pi extension');
    const detail = words(event.message ?? event.placeholder ?? event.prefill);
    this.#emit({ type: 'question.request', time: Date.now(), request: { requestId, questions: [{
      question, ...(detail ? { detail } : {}), hideCustomInput: labels.length > 0,
      options: labels.map(label => ({ label })), multiSelect: false,
    }] } });
  }

  #settle(requestId) {
    const pending = this.#pending.get(requestId);
    if (!pending) return;
    clearTimeout(pending.timer);
    this.#pending.delete(requestId);
    this.#emit({ type: 'question.settled', requestId });
  }

  respond(requestId, answer) {
    const pending = this.#pending.get(requestId);
    if (!pending) throw new AgentError('question-gone', 'Pi is no longer waiting for this reply.');
    const { labels, id, method } = pending;
    let response = { cancelled: true };
    if (answer !== null) {
      const first = answer?.answers?.[0];
      if (!first || answer.answers.length !== 1) throw bad();
      if (labels.length) {
        const selected = first.selected?.[0];
        if (first.selected?.length !== 1 || !labels.includes(selected) || first.custom) throw bad();
        response = method === 'confirm' ? { confirmed: selected === labels[0] } : { value: selected };
      } else {
        if (first.selected?.length || typeof first.custom !== 'string') throw bad();
        response = { value: first.custom };
      }
    }
    this.#process.respond(id, response);
    this.#settle(requestId);
  }

  clear() {
    for (const requestId of this.#pending.keys()) {
      try { this.respond(requestId, null); }
      catch { this.#settle(requestId); }
    }
  }
}
