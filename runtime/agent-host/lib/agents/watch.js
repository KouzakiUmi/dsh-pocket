// One read-only observer. Capture the snapshot synchronously with attachment.
// Only live traffic competes for the slow reader's queue during chunked replay.
import { AgentError } from './hub.js';
import { agentFailure } from './commands.js';

const MAX_QUEUED_BYTES = 4 * 1024 * 1024;
const REPLAY_BYTES = 512 * 1024;
const MAX_EVENT_BYTES = 16 * 1024 * 1024;
const MAX_HISTORY_BYTES = 64 * 1024 * 1024;
const bytesOf = value => Buffer.byteLength(JSON.stringify(value));
const DONE = Object.freeze({ value: undefined, done: true });

// The first item is the usual attachment. Mark continuations explicitly so a
// reader never applies historical controls or approvals as new live changes.
// Validate before the first reply, retaining sizes, not a second serialized log.
export function* attachmentFrames({ events, ...view }) {
  const { key, instanceId } = view;
  const continuation = { op: 'events', key, instanceId };
  const headerBytes = bytesOf({ ...view, events: [], replayMore: true });
  if (headerBytes > MAX_QUEUED_BYTES - 1024) throw new AgentError('too-large', 'agent attachment metadata exceeds the message limit');
  let total = headerBytes;
  const sizes = events.map(event => {
    const size = bytesOf(event);
    if (size > MAX_EVENT_BYTES) throw new AgentError('too-large', 'an agent history event exceeds 16 MiB');
    total += size + 1;
    if (total > MAX_HISTORY_BYTES) throw new AgentError('too-large', 'agent history exceeds 64 MiB');
    return size;
  });
  const overhead = bytesOf({ ...continuation, events: [], replayMore: false });
  let first = true, start = 0;
  while (first || start < events.length) {
    let bytes = first ? headerBytes : overhead;
    let end = start;
    while (end < events.length && bytes + sizes[end] + 1 <= REPLAY_BYTES) bytes += sizes[end++] + 1;
    if (first || end > start) {
      const more = end < events.length;
      yield { ...(first ? view : continuation), events: events.slice(start, end),
        ...(!first || more ? { replayMore: more } : {}) };
      first = false;
      start = end;
      continue;
    }

    // A tool result can itself exceed one frame. JSON text uses at most three
    // UTF-8 bytes per UTF-16 unit, including escaping quotes and backslashes.
    const text = JSON.stringify(events[start]);
    const step = Math.floor((REPLAY_BYTES - overhead - 128) / 3);
    for (let offset = 0; offset < text.length;) {
      let next = Math.min(offset + step, text.length);
      if (next < text.length && /[\uD800-\uDBFF]/.test(text[next - 1])) next--;
      const done = next === text.length;
      yield { ...continuation, events: [], replayMore: !done || start + 1 < events.length,
        replayFragment: { offset, text: text.slice(offset, next), done } };
      offset = next;
    }
    start++;
  }
}

// Public Typert RemoteError uses this structural marker across realms/bundles.
export function remoteAgentError(error) {
  const { code, message } = agentFailure(error);
  return Object.assign(new AgentError(code, message), { isDSHRemoteError: true, details: {} });
}

export function watchAgent(hub, key, signals = [], replayChunks = false) {
  const queue = [], readers = new Set();
  let queuedBytes = 0, detach, replay, ended = false, failure;
  const wake = () => { for (const resolve of readers) resolve(); readers.clear(); };
  const finish = (error, drain = false) => {
    // A close can arrive before the first pull validates the retained history.
    // If that replay fails, discard the queued close and preserve the original error.
    if (ended && !(error && replay)) return;
    ended = true;
    failure = error && remoteAgentError(error);
    if (!drain) { replay = undefined; queue.length = 0; queuedBytes = 0; }
    detach?.();
    detach = undefined;
    for (const signal of signals) signal?.removeEventListener('abort', abort);
    wake();
  };
  const abort = () => finish();
  const enqueue = message => {
    if (ended) return;
    const bytes = bytesOf(message);
    if (queuedBytes + bytes > MAX_QUEUED_BYTES) {
      finish(new AgentError('watch-overflow', 'agent watch exceeded its buffered byte limit; attach again to reconcile'));
      return;
    }
    queue.push({ message, bytes });
    queuedBytes += bytes;
    wake();
  };
  const receive = message => {
    enqueue(message);
    if (message.op === 'closed') finish(undefined, true);
  };
  for (const signal of signals) signal?.addEventListener('abort', abort, { once: true });
  if (signals.some(signal => signal?.aborted)) finish();
  void (async () => {
    if (ended) return;
    const attach = await hub.prepareAttachment(key);
    if (ended) return;
    const { detach: release, ...view } = attach(receive);
    if (ended) return release();
    detach = release;
    if (replayChunks) {
      replay = attachmentFrames({ op: 'attached', ...view });
      wake();
    } else enqueue({ op: 'attached', ...view });
  })().catch(finish);

  return {
    [Symbol.asyncIterator]() { return this; },
    async next() {
      while (!replay && !queue.length && !ended) await new Promise(resolve => readers.add(resolve));
      if (failure) throw failure;
      if (replay) {
        try {
          const frame = replay.next();
          if (!frame.value.replayMore) replay = undefined;
          return frame;
        } catch (error) {
          finish(error);
          throw failure ?? remoteAgentError(error);
        }
      }
      const entry = queue.shift();
      if (!entry) return DONE;
      queuedBytes -= entry.bytes;
      return { value: entry.message, done: false };
    },
    async return() {
      finish(); replay = undefined; queue.length = 0; queuedBytes = 0; failure = undefined;
      return DONE;
    },
  };
}
