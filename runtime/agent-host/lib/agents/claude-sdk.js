// The Claude Agent SDK is not bundled (it ships the Claude Code runtime and
// weighs far more than everything else here): it is installed on the host the
// first time someone picks Claude Code, into the bridge's own data directory,
// and the bundled backend is pointed at it.
import { accessSync, constants, existsSync, mkdirSync, readFileSync, statSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { pathToFileURL } from 'node:url';
import { installPackages } from './package-install.js';

const PACKAGE = '@anthropic-ai/claude-agent-sdk';

export function claudeSdkDir(dataRoot) {
  return join(dataRoot, 'claude-sdk');
}

function installedVersion(dir) {
  try {
    return JSON.parse(readFileSync(join(dir, 'node_modules', PACKAGE, 'package.json'), 'utf8')).version;
  } catch {
    return undefined;
  }
}

/** The Claude Code runtime an installed SDK carries for this platform; it signs in a host that has no `claude` of its own. */
export function bundledClaude(dataRoot) {
  const scope = join(claudeSdkDir(dataRoot), 'node_modules', '@anthropic-ai');
  return ['', '-musl']
    .map(libc => join(scope, `claude-agent-sdk-${process.platform}-${process.arch}${libc}`, process.platform === 'win32' ? 'claude.exe' : 'claude'))
    .find(file => {
      try {
        accessSync(file, constants.X_OK);
        return statSync(file).isFile();
      } catch { return false; }
    });
}

/** Point the bundled backend at an installed SDK; false when none is installed. */
export function useInstalledClaudeSdk(module, dataRoot) {
  const dir = claudeSdkDir(dataRoot);
  const version = installedVersion(dir);
  if (version === undefined) return false;
  // Resolution starts next to the importing module: a shim inside the prefix
  // finds the prefix's node_modules.
  const shim = join(dir, 'claude-agent-sdk.mjs');
  if (!existsSync(shim)) writeFileSync(shim, `export * from '${PACKAGE}';\n`);
  module.useClaudeSdkModule(pathToFileURL(shim).href, version);
  return true;
}

export async function installClaudeSdk(dataRoot, version, { signal, onProgress, verify } = {}) {
  const dir = claudeSdkDir(dataRoot);
  mkdirSync(dir, { recursive: true });
  if (!existsSync(join(dir, 'package.json'))) writeFileSync(join(dir, 'package.json'), '{"private":true}\n');
  const result = await installPackages([{ name: PACKAGE, version }], { directory: dir, signal, onProgress });
  let ok = result.code === 0 && !signal?.aborted && installedVersion(dir) === version;
  if (ok && !bundledClaude(dataRoot)) {
    ok = false;
    result.tail.push('The Claude SDK platform executable was not installed.');
  } else if (ok && verify) {
    ok = (await verify())?.installed === true && !signal?.aborted;
    if (!ok) result.tail.push('The installed Claude SDK could not be loaded.');
  } else if (!ok && result.code === 0) result.tail.push(`Expected ${PACKAGE}@${version} was not installed.`);
  if (signal?.aborted) result.tail.push('SDK installation was cancelled.');
  onProgress?.({ stage: ok ? 'complete' : 'failed', manager: result.manager?.name });
  return ok ? { ok: true } : { ok: false, tail: result.tail.slice(-20) };
}
