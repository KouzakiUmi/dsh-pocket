// Pocket's guest owns these paths; arbitrary Host/global CLI installs do not.
import { createHash, randomUUID } from 'node:crypto';
import { closeSync, constants, fstatSync, lstatSync, mkdirSync, mkdtempSync, openSync, readFileSync, readlinkSync, realpathSync,
  renameSync, rmdirSync, rmSync, writeFileSync } from 'node:fs';
import { open } from 'node:fs/promises';
import { dirname, join, resolve } from 'node:path';
import { fileURLToPath } from 'node:url';

const GUEST_MODULE = '/opt/dsh-go/dsh-go-bridge/lib/agents/agent-uninstall.js';
const ANDROID_ROOT = /^\/data\/(?:data|user\/\d+)\/io\.github\.kouzakiumi\.dsh_pocket(?:\.run)?\/files\/runtime\/rootfs$/;

export function pocketGuestRoot() {
  const root = process.env.DSH_GO_RUNTIME_ROOT;
  if (process.platform !== 'linux' || !root || !ANDROID_ROOT.test(root)) return undefined;
  const file = fileURLToPath(import.meta.url);
  if (file === GUEST_MODULE && !process.env.DSH_GO_DIRECT_ROOTFS) return '/';
  if (file === root + GUEST_MODULE && process.env.DSH_GO_DIRECT_ROOTFS === root) return root;
}

function stat(path) {
  try { return lstatSync(path); } catch (error) {
    if (error.code !== 'ENOENT') throw error;
  }
}

function realDirectory(path) {
  return stat(path)?.isDirectory() && realpathSync(path) === path;
}

function officialPackage(path, name, version) {
  if (!realDirectory(path)) return false;
  const manifest = join(path, 'package.json');
  const file = stat(manifest);
  if (!file?.isFile() || file.size > (1 << 20)) return false;
  const metadata = JSON.parse(readFileSync(manifest, 'utf8'));
  if (metadata.name !== name || typeof metadata.version !== 'string') return false;
  // Pocket manages the local npm location, including terminal installs
  // and upgrades. A native alias must match its own OS and architecture.
  if (name === '@openai/codex') {
    const release = /^\d+\.\d+\.\d+(?:-(?:alpha|beta|rc|nightly)[.\d]*)?(-linux-(?:arm64|x64))?$/;
    const installed = release.exec(metadata.version);
    return !!installed && installed[1] === release.exec(version)?.[1];
  }
  return metadata.version === version;
}

function identity(file) {
  return [file.dev, file.ino, file.size, file.mtimeMs, file.ctimeMs];
}

function fileFingerprint(path) {
  const file = stat(path);
  if (!file?.isFile() || realpathSync(path) !== path) return undefined;
  return identity(file);
}

export function managedAgyFingerprint() {
  const root = pocketGuestRoot();
  if (root === undefined) return undefined;
  return fileFingerprint(join(root, 'usr/local/bin/agy'));
}

/** Publish only Pocket's original exact-file receipt. Never edit the executable. */
export function writeManagedAgyReceipt(dataRoot, fingerprint, stillCurrent = () => true) {
  const staged = join(dataRoot, '.pocket-managed-agy-' + randomUUID());
  const fd = openSync(staged, 'wx', 0o600);
  let committed = false;
  try {
    let written;
    try {
      writeFileSync(fd, JSON.stringify(fingerprint));
      written = identity(fstatSync(fd));
    } finally { closeSync(fd); }
    if (JSON.stringify(fileFingerprint(staged)) !== JSON.stringify(written) || !stillCurrent()) return false;
    renameSync(staged, join(dataRoot, 'pocket-managed-agy.json'));
    committed = true;
    return true;
  } finally {
    if (!committed) rmSync(staged, { force: true });
  }
}

// SHA-256 of the extracted "antigravity" executable, not of the tarball.
// gs://antigravity-public/antigravity-cli/1.6.5-6320729260687360/linux-arm/cli_linux_arm64.tar.gz
const AGY_ARM64 = { size: 354112488, sha256: '1358e4e48e59cb27444b34ae3e3dd8748486100ec76d643b187adccd0d0147ab' };

// A directory's mtime and ctime change as we create children. Track its identity instead.
function receiptDirectory(path) {
  const dir = stat(path);
  if (!dir) return null;
  if (!dir.isDirectory() || realpathSync(path) !== path) throw new Error('invalid receipt directory');
  return [dir.dev, dir.ino];
}

function receiptParents(dataRoot) {
  return [dirname(dirname(dataRoot)), dirname(dataRoot), dataRoot];
}

/** Listing is metadata-only. A stale receipt must still be one of ours to replace it. */
export function agyInstallCandidate(dataRoot, resolveCommand) {
  const root = pocketGuestRoot();
  if (root === undefined || process.arch !== 'arm64' || dataRoot !== join(root, 'root/.dsh/dsh-go/agents')) return;
  const binary = join(root, 'usr/local/bin/agy');
  if (resolveCommand('agy') !== binary) return;
  const parents = receiptParents(dataRoot).map(receiptDirectory);
  if (!parents[0]) return; // A real ~/.dsh must already exist. Never create a home.
  const file = stat(binary);
  if (!file?.isFile() || file.nlink !== 1 || file.size !== AGY_ARM64.size || realpathSync(binary) !== binary) return;
  const fingerprint = identity(file);
  const record = join(dataRoot, 'pocket-managed-agy.json');
  const proof = stat(record);
  if (!proof) return { binary, fingerprint, parents };
  if (!proof.isFile() || proof.nlink !== 1 || proof.size > 4096) return;
  const raw = readFileSync(record, 'utf8');
  const prior = JSON.parse(raw);
  if (!Array.isArray(prior) || prior.length !== 5 || !prior.every(Number.isFinite) ||
      JSON.stringify(prior) !== raw || JSON.stringify(fingerprint) === raw) return;
  return { binary, fingerprint, parents, previous: identity(proof), raw };
}

/** Hash a bounded, no-follow descriptor off the synchronous list path. Recheck both
 * directory entries, PATH and session ownership just before publishing the receipt. */
export async function verifyAgyInstall(dataRoot, start, candidate, signal) {
  const current = () => JSON.stringify(candidate()) === JSON.stringify(start) && !signal.aborted;
  if (!start || !current()) return false;
  const file = await open(start.binary, constants.O_RDONLY | constants.O_NOFOLLOW | constants.O_NONBLOCK);
  try {
    const matches = info => info.isFile() && info.nlink === 1 &&
      JSON.stringify(identity(info)) === JSON.stringify(start.fingerprint);
    if (!matches(await file.stat())) return false;
    const hash = createHash('sha256');
    const chunk = Buffer.allocUnsafe(256 * 1024);
    let remaining = AGY_ARM64.size;
    while (remaining > 0) {
      signal.throwIfAborted();
      const { bytesRead } = await file.read(chunk, 0, Math.min(remaining, chunk.length));
      if (!bytesRead) return false;
      hash.update(chunk.subarray(0, bytesRead));
      remaining -= bytesRead;
    }
    if (hash.digest('hex') !== AGY_ARM64.sha256 || !matches(await file.stat())) return false;
  } finally {
    await file.close();
  }
  // Old installations can predate the dsh-go/agents tree. Only a successful
  // digest check may create these two directories, one real child at a time.
  const paths = receiptParents(dataRoot);
  const created = [];
  let committed = false;
  try {
    for (let i = 1; i < paths.length; i++) {
      if (start.parents[i]) continue;
      if (!current()) return false;
      mkdirSync(paths[i], { mode: 0o700 });
      const own = receiptDirectory(paths[i]);
      if (!own) return false;
      start.parents[i] = own;
      created.push([paths[i], own]);
    }
    committed = current() && writeManagedAgyReceipt(dataRoot, start.fingerprint, current);
    return committed;
  } finally {
    if (!committed) for (const [path, own] of created.reverse()) {
      try {
        if (JSON.stringify(receiptDirectory(path)) === JSON.stringify(own)) rmdirSync(path);
      } catch { /* Never traverse or remove a replacement or a non-empty directory. */ }
    }
  }
}

/** READ-ONLY plan, computed again after confirmation. All paths are intrinsic, never from RPC. */
export function planManagedRemoval(id, spec, dataRoot, { root = pocketGuestRoot() } = {}) {
  if (root === undefined || !spec) return [];
  const prefix = join(root, 'usr/local');
  if (id === 'acp:agy') {
    const binary = join(prefix, 'bin/agy');
    const record = join(dataRoot, 'pocket-managed-agy.json');
    const proof = stat(record);
    if (!proof?.isFile() || proof.size > 4096) return [];
    const fingerprint = fileFingerprint(binary);
    return fingerprint && JSON.stringify(fingerprint) === readFileSync(record, 'utf8')
      ? [binary] : [];
  }
  if (id === 'claude') {
    // The SDK prefix is dedicated to Pocket; account data is not inside it.
    const scoped = join(root, 'root/.dsh/dsh-go/agents/claude-sdk');
    if (dataRoot !== dirname(scoped) && !(root !== '/' && dataRoot === '/root/.dsh/dsh-go/agents')) return [];
    const library = join(scoped, 'node_modules');
    if (officialPackage(join(library, '@anthropic-ai/claude-agent-sdk'), '@anthropic-ai/claude-agent-sdk', spec.version)
        && realDirectory(scoped) && realDirectory(library)) return [library];
    return [];
  }
  if (id !== 'codex' && id !== 'acp:pi') return [];
  // Direct wraps process.execPath under opt/dsh-app/direct/bin, so npm
  // can install there as well as in the standard guest prefix. Check both
  // before selecting any files. A conflicting package invalidates the plan.
  const prefixes = [prefix, join(root, 'opt/dsh-app/direct')];
  const removals = [];
  for (const base of prefixes) {
    for (const { name, version } of spec.packages) {
      const path = join(base, 'lib/node_modules', name);
      if (!stat(path)) continue;
      const alias = /^npm:(@openai\/codex)@([\d.]+-linux-(?:arm64|x64))$/.exec(version);
      if (!officialPackage(path, alias?.[1] ?? name, alias?.[2] ?? version)) return [];
      removals.push(path);
    }
  }
  if (!removals.length) return [];
  const shims = [];
  const names = id === 'codex' ? ['codex'] : ['pi', 'pi-acp'];
  for (const base of prefixes) {
    const bins = join(base, 'bin');
    if (!realDirectory(bins)) continue;
    for (const name of names) {
      const file = join(bins, name);
      if (!stat(file)?.isSymbolicLink()) continue;
      const target = resolve(bins, readlinkSync(file));
      if (removals.some(owned => target.startsWith(owned + '/'))) shims.push(file);
    }
  }
  return [...shims, ...removals];
}

/** Move each selected entry atomically before deleting its tree; don't traverse linked children. */
export function removeManagedPaths(paths) {
  for (const path of paths) {
    const quarantined = mkdtempSync(join(dirname(path), '.pocket-uninstall-'));
    try {
      renameSync(path, join(quarantined, 'removed'));
    } catch (error) {
      rmSync(quarantined, { recursive: true, force: true });
      throw error;
    }
    rmSync(quarantined, { recursive: true, force: true });
  }
}
