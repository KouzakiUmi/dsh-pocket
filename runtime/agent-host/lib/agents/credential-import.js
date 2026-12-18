// One-time local Android credential import for channel-save. A Kotlin-created
// ticket names a DSH API-key ref plus the channel name/endpoints the App asked
// for; only this exact request may consume it. No ticket, key or host path is
// ever returned in an error.
import { closeSync, constants, fstatSync, lstatSync, openSync, readFileSync, renameSync, unlinkSync } from 'node:fs';
import { randomUUID } from 'node:crypto';
import { homedir } from 'node:os';
import { join, resolve } from 'node:path';
import { checkedKey } from './api-keys.js';
import { AgentError } from './errors.js';

const TICKET = /^[0-9a-f]{32}$/;
const REF = /^[A-Za-z_][A-Za-z0-9_.:-]{0,127}$/;
const RESERVED_REF = /(?:oauth|password|passwd|session|cookie|refresh|private|secret|ssh|login|jwt|access[_-]?token|id[_-]?token|bearer|credential|authorization|passphrase|certificate|keychain|(?:^|[_.:-])(?:AUTH|TOKEN|GITHUB|DSH_GO)(?:[_.:-]|$))/i;
const MAX_AGE_MS = 2 * 60 * 1000;
const MAX_TICKET_BYTES = 64 * 1024;
const TICKET_KEYS = new Set(['ref', 'name', 'endpoints', 'createdAt']);

const bad = message => new AgentError('bad-request', message);
const isRecord = value => typeof value === 'object' && value !== null && !Array.isArray(value);

/** A DSH credential ref that may name an API key, never an OAuth/session/etc. secret. */
export function validDshImportRef(ref) {
  if (typeof ref !== 'string' || !REF.test(ref)) return false;
  if (ref.toUpperCase().startsWith('CHANNEL_')) return false;
  return !RESERVED_REF.test(ref);
}

function dshHome() {
  const configured = process.env.DSH_HOME?.trim();
  if (configured === '~') return homedir();
  if (configured?.startsWith('~/')) return join(homedir(), configured.slice(2));
  return configured || join(homedir(), '.dsh');
}

/** Only the stock Android guest layout (DSH_HOME/dsh-go/agents) may import. */
export function dshImportAvailable(dataRoot) {
  if (!process.env.DSH_GO_RUNTIME_ROOT?.trim()) return false;
  if (typeof dataRoot !== 'string' || !dataRoot) return false;
  return resolve(dataRoot) === resolve(dshHome(), 'dsh-go', 'agents');
}

/** The DSH home, dsh-go and agents directories below it must be real directories, never symlinks. */
function safeDshDataRoot(dataRoot) {
  try {
    const home = dshHome();
    const go = join(home, 'dsh-go');
    const agents = join(go, 'agents');
    if (resolve(dataRoot) !== resolve(agents)) return false;
    for (const directory of [home, go, agents]) {
      const info = lstatSync(directory);
      if (!info.isDirectory() || info.isSymbolicLink()) return false;
    }
    return true;
  } catch {
    return false;
  }
}

/** Reject ticket/key/channelId/ref combinations and unusable hosts before touching a ticket. */
export function validateDshImportRequest(raw, dataRoot) {
  if (raw.dshImport === undefined) return false;
  if (raw.key !== undefined || raw.channelId !== undefined || raw.ref !== undefined) {
    throw bad('dshImport cannot be combined with key, channelId or ref');
  }
  if (typeof raw.dshImport !== 'string' || !TICKET.test(raw.dshImport)) {
    throw bad('dshImport must be a 32-character lowercase hex ticket');
  }
  if (!dshImportAvailable(dataRoot)) throw bad('credential import is unavailable');
  return true;
}

function drop(file) {
  try { unlinkSync(file); } catch { /* already taken or not removable */ }
}

function sameEndpoints(ticket, requested) {
  if (!isRecord(ticket) || !isRecord(requested)) return false;
  const left = Object.keys(ticket).sort();
  const right = Object.keys(requested).sort();
  if (left.length !== right.length) return false;
  for (var i = 0; i < left.length; i++) {
    if (left[i] !== right[i] || typeof ticket[left[i]] !== 'string' || ticket[left[i]] !== requested[left[i]]) return false;
  }
  return true;
}

/**
 * Atomically takes and deletes `.import-<ticket>.json`, validates its content
 * against the actual channel request, and returns the referenced API key.
 * The returned key is only for the channel save; it is never logged or echoed.
 */
export function consumeDshImport(ticket, {
  dataRoot, tokens, fields, requestName, requestEndpoints, now = Date.now(),
}) {
  if (typeof ticket !== 'string' || !TICKET.test(ticket)) throw bad('credential import failed');
  if (!dshImportAvailable(dataRoot)) throw bad('credential import is unavailable');
  if (!safeDshDataRoot(dataRoot)) throw bad('credential import failed');
  const name = requestName ?? fields?.name;
  const endpoints = requestEndpoints ?? fields?.endpoints;
  if (typeof name !== 'string' || !isRecord(endpoints)) {
    throw bad('credential import failed');
  }
  const path = join(dataRoot, `.import-${ticket}.json`);
  let initial;
  try {
    initial = lstatSync(path);
  } catch {
    throw bad('credential import failed');
  }
  // Never follow a symlink out of the data root; remove only the link itself.
  if (!initial.isFile() || initial.isSymbolicLink()) {
    if (initial.isSymbolicLink()) drop(path);
    throw bad('credential import failed');
  }
  if (initial.size > MAX_TICKET_BYTES) {
    drop(path);
    throw bad('credential import failed');
  }

  const claimed = join(dataRoot, `.import-${ticket}.${randomUUID()}.taken`);
  let fd;
  let source;
  try {
    try {
      renameSync(path, claimed);
    } catch {
      throw bad('credential import failed');
    }
    let info;
    try {
      info = lstatSync(claimed);
    } catch {
      throw bad('credential import failed');
    }
    if (!info.isFile() || info.isSymbolicLink() || info.size > MAX_TICKET_BYTES) {
      throw bad('credential import failed');
    }
    try {
      fd = openSync(claimed, constants.O_RDONLY | (constants.O_NOFOLLOW ?? 0));
      const opened = fstatSync(fd);
      if (!opened.isFile() || opened.size > MAX_TICKET_BYTES) throw bad('credential import failed');
      source = readFileSync(fd, 'utf8');
    } catch (error) {
      if (error instanceof AgentError) throw error;
      throw bad('credential import failed');
    }
  } finally {
    if (fd !== undefined) {
      try { closeSync(fd); } catch { /* best effort */ }
    }
    drop(claimed);
  }

  let payload;
  try {
    payload = JSON.parse(source);
  } catch {
    throw bad('credential import failed');
  }
  if (!isRecord(payload) || Object.keys(payload).length !== TICKET_KEYS.size ||
      Object.keys(payload).some(key => !TICKET_KEYS.has(key))) {
    throw bad('credential import failed');
  }
  if (typeof payload.ref !== 'string' || !validDshImportRef(payload.ref)) {
    throw bad('credential import failed');
  }
  if (typeof payload.name !== 'string' || payload.name !== name) {
    throw bad('credential import failed');
  }
  if (!sameEndpoints(payload.endpoints, endpoints)) {
    throw bad('credential import failed');
  }
  if (typeof payload.createdAt !== 'number' || !Number.isFinite(payload.createdAt)) {
    throw bad('credential import failed');
  }
  const age = now - payload.createdAt;
  if (age < 0 || age > MAX_AGE_MS) throw bad('credential import failed');

  let rawKey;
  try {
    rawKey = tokens?.read?.(payload.ref);
  } catch {
    throw bad('credential import failed');
  }
  if (typeof rawKey !== 'string' || rawKey.length === 0) throw bad('credential import failed');
  return checkedKey(rawKey);
}
