// Pocket's guest owns these paths; arbitrary Host/global CLI installs do not.
import { lstatSync, readFileSync, readlinkSync, realpathSync, renameSync, mkdtempSync, rmSync } from 'node:fs';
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

function fileFingerprint(path) {
  const file = stat(path);
  if (!file?.isFile() || realpathSync(path) !== path) return undefined;
  return [file.dev, file.ino, file.size, file.mtimeMs, file.ctimeMs];
}

export function managedAgyFingerprint() {
  const root = pocketGuestRoot();
  if (root === undefined) return undefined;
  return fileFingerprint(join(root, 'usr/local/bin/agy'));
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
