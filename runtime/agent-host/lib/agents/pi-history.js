// Pi owns the transcript and its directory. Browsing must never start a model,
// mutate pi-acp's map, or interpret a missing --session file as a new chat.
import { constants } from 'node:fs';
import { lstat, open, opendir, readFile, realpath } from 'node:fs/promises';
import { homedir } from 'node:os';
import { fileURLToPath } from 'node:url';
import { isAbsolute, join, relative, resolve, sep } from 'node:path';
import { piFile } from './api-keys.js';
import { AgentError } from './errors.js';

const changed = () => new AgentError('session-changed', 'The saved Pi session has moved or changed. Refresh the list before reopening it.');
const hostPath = file => resolve(globalThis[Symbol.for('dsh.go.direct')]?.toHost(file) ?? file);
const same = (left, right) => typeof left === 'string' && typeof right === 'string' &&
  isAbsolute(left) && isAbsolute(right) && relative(hostPath(left), hostPath(right)) === '';
const beneath = (base, file) => {
  const name = relative(base, file);
  return !!name && name !== '..' && !name.startsWith('..' + sep) && !isAbsolute(name);
};
const parse = value => { try { return JSON.parse(value); } catch { return undefined; } };

async function readConfig(file, limit) {
  try {
    const entry = await lstat(file);
    if (!entry.isFile() || entry.size > limit) throw changed();
    const config = parse(await readFile(file, 'utf8'));
    if (!config || typeof config !== 'object' || Array.isArray(config)) throw changed();
    return config;
  } catch (error) {
    if (error.code === 'ENOENT') return {};
    throw changed();
  }
}

// Pi 1.10 uses the child's original working directory for relative paths.
// A workspace setting is only consulted for that workspace, never as authority
// to scan other projects. A global scan cannot infer project-specific roots.
async function directory(cwd) {
  const local = cwd ? await readConfig(join(hostPath(cwd), '.pi', 'settings.json'), 2 * 1024 * 1024) : {};
  const global = await readConfig(piFile('settings.json'), 2 * 1024 * 1024);
  const setting = process.env.PI_CODING_AGENT_SESSION_DIR || local.sessionDir || global.sessionDir;
  if (typeof setting === 'string' && setting.trim()) {
    const path = setting === '~' ? homedir()
      : setting.startsWith('~/') || setting.startsWith('~' + sep) ? join(homedir(), setting.slice(2))
      : setting.startsWith('file://') ? fileURLToPath(setting) : setting;
    if (isAbsolute(path) || cwd) return { root: hostPath(resolve(cwd || '.', path)), custom: true };
  }
  return { root: hostPath(piFile('sessions')), custom: false };
}

async function* files({ root, custom }) {
  let entries;
  try { entries = await opendir(root); }
  catch (error) { if (error.code === 'ENOENT') return; throw error; }
  for await (const item of entries) {
    const file = join(root, item.name);
    if (!custom && item.isDirectory()) yield* files({ root: file, custom: true });
    else if (item.isFile() && item.name.endsWith('.jsonl')) yield file;
  }
}

const WINDOW = 32 * 1024;
async function readAt(handle, offset, size) {
  const buf = Buffer.allocUnsafe(size);
  const { bytesRead } = await handle.read(buf, 0, size, offset);
  return buf.toString('utf8', 0, bytesRead);
}

function describe(header, body, complete, file, stat) {
  let title, first, edited = !complete, model;
  for (const line of body) {
    const item = parse(line);
    if (item?.type === 'session_info' && typeof item.name === 'string') title = item.name.trim();
    if (item?.type === 'context_edit') edited = true;
    if (item?.type === 'model_change' && typeof item.provider === 'string' && typeof item.modelId === 'string') {
      model = item.provider + '/' + item.modelId;
    }
    if (!first && !edited && item?.type === 'message' && item.message?.role === 'user') {
      const text = item.message.content;
      const value = Array.isArray(text) ? text.find(block => block?.type === 'text')?.text : text;
      if (typeof value === 'string') first = value.replace(/\s+/g, ' ').trim();
    }
  }
  return {
    id: header.id, cwd: header.cwd, file,
    createdAt: Date.parse(header.timestamp) || stat.birthtimeMs || stat.mtimeMs,
    updatedAt: Math.trunc(stat.mtimeMs), model,
    title: { text: (title || (!edited && first) || '').slice(0, 160) },
  };
}

async function inspect(file, details) {
  const handle = await open(file, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0) | (constants.O_NONBLOCK ?? 0));
  try {
    const stat = await handle.stat();
    if (!stat.isFile() || !stat.size) return;
    const [line, ...body] = (await readAt(handle, 0, Math.min(stat.size, WINDOW))).split('\n');
    const header = parse(line);
    if (header?.type !== 'session' || typeof header.id !== 'string' || !header.id || header.id.length > 512 ||
        typeof header.cwd !== 'string' || !isAbsolute(header.cwd)) return;
    if (!details) return { id: header.id, cwd: header.cwd, file };
    if (stat.size > WINDOW) {
      body.pop(); // Both boundary fragments may be large images.
      const last = await readAt(handle, Math.max(WINDOW - 1, stat.size - WINDOW), WINDOW);
      body.push(...last.split('\n').slice(1));
    }
    return describe(header, body, stat.size <= WINDOW, file, stat);
  } finally { await handle.close(); }
}

export async function listPiSessions({ cwd } = {}) {
  const rows = new Map();
  for await (const file of files(await directory(cwd))) {
    let row;
    try { row = await inspect(file, true); }
    catch (error) { if (['ENOENT', 'ELOOP'].includes(error.code)) continue; throw error; }
    if (!row) continue;
    // No dependable identity for two transcripts with the same session ID.
    rows.set(row.id, rows.has(row.id) ? null : row);
  }
  return [...rows.values()].filter(row => row && (!cwd || same(cwd, row.cwd))).sort((a, b) => b.updatedAt - a.updatedAt);
}

async function verified(root, file, target) {
  if (!file || !isAbsolute(file) || !file.endsWith('.jsonl')) throw changed();
  file = hostPath(file);
  const realRoot = await realpath(root);
  if (!beneath(root, file) || relative(realRoot, await realpath(file)) !== relative(root, file)) throw changed();
  const row = await inspect(file, false);
  if (row?.id !== target.sessionId || (target.cwd && !same(target.cwd, row.cwd))) throw changed();
  return row;
}

// pi-acp 0.0.36 trusts its session-map even if that path was removed, truncated
// or replaced with another transcript. Check it before making room in the hub.
export async function checkPiMapping(target) {
  try {
    const map = await readConfig(join(homedir(), '.pi', 'pi-acp', 'session-map.json'), 16 * 1024 * 1024);
    if (map.version !== 1 || !map.sessions || !Object.hasOwn(map.sessions, target.sessionId)) return;
    const row = map.sessions[target.sessionId];
    if (row?.sessionId !== target.sessionId || !row.cwd) throw changed();
    const saved = await verified((await directory(target.cwd ?? row.cwd)).root, row.sessionFile, target);
    if (!same(row.cwd, saved.cwd)) throw changed();
    return saved;
  } catch { throw changed(); }
}

// Direct RPC uses an exact saved file. Never let the CLI guess by prefix or
// resume another project when a previous path no longer exists.
export async function resolvePiSession(target) {
  try {
    const dir = await directory(target.cwd);
    let match;
    for await (const file of files(dir)) {
      let row;
      try { row = await inspect(file, false); }
      catch (error) { if (error.code === 'ENOENT') continue; throw error; }
      if (row?.id !== target.sessionId) continue;
      if (match) throw changed();
      match = file;
    }
    return await verified(dir.root, match, target);
  } catch { throw changed(); }
}

export async function confirmPiSession(target, saved, state) {
  try {
    if (target.sessionId !== state.sessionId || !same(saved.file, state.sessionFile)) throw changed();
    await verified((await directory(target.cwd ?? saved.cwd)).root, saved.file, target);
  } catch { throw changed(); }
}
