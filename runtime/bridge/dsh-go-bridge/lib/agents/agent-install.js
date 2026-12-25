// Only fixed built-in ids can install. Never run a Host hint or a remote
// installer script. Installation does not log in or open a conversation.
import { createHash } from 'node:crypto';
import { chmodSync, copyFileSync, createWriteStream, existsSync, linkSync, lstatSync, mkdirSync, mkdtempSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { homedir, tmpdir } from 'node:os';
import { join } from 'node:path';
import { Readable } from 'node:stream';
import { pipeline } from 'node:stream/promises';
import { installClaudeSdk } from './claude-sdk.js';
import { cleanAgentDiagnostic } from './diagnostics.js';
import { installPackages, runManager } from './package-install.js';
import { managedAgyFingerprint } from './agent-uninstall.js';

const CODEX_VERSION = '0.179.0';
const PI_VERSION = '1.10.0';
const PI_ACP_VERSION = '0.0.36';
const MB = 1 << 20;
const globalBin = join(process.env.DSH_GO_DIRECT_ROOTFS || '/', 'usr/local/bin');
const cliPackages = new Map([
  ['acp:perch', { name: 'perchai-cli', version: '2.4.155' }],
  ['acp:opencode', { name: 'opencode-ai', version: '1.19.6' }],
  ['acp:qwen', { name: '@qwen-code/qwen-code', version: '0.31.1' }],
  ['acp:devin', { name: 'devin', version: '3000.18.2' }],
]);

// Pinned from https://prod.download.cli.kiro.dev/stable/index.json. Kiro 3
// ships a single executable. The similarly named npm package is unrelated.
const KIRO_VERSION = '3.14.0';
const kiroArchives = {
  'aarch64-linux': [172487906, 'e13f4ccd2465034688186ef92f06ff12779227a557e1cd18a8229f3d75f34d4b'],
  'x86_64-linux': [178927699, '71ff4460f103fc482eb5e4a44906e8355b95b3ce6594f26e62f1c93744360c40'],
  'aarch64-linux-musl': [174913143, '0888cb091d73c16e2a101c31190a9d81ac2ee9003c7e5a467c7de42ef54a8d9e'],
  'x86_64-linux-musl': [183073358, '73e3622c4f0b6b5c8271029b3b801acc6a7fab6c5934050ece83ee01bd41f624'],
};

function kiroRelease() {
  const arch = { arm64: 'aarch64', x64: 'x86_64' }[process.arch];
  if (process.platform !== 'linux' || !arch) return;
  const [major, minor] = (process.report.getReport().header.glibcVersionRuntime ?? '').split('.').map(Number);
  const gnu = major > 2 || (major === 2 && minor >= (arch === 'aarch64' ? 39 : 34));
  const target = `${arch}-linux${gnu ? '' : '-musl'}`;
  const [size, sha256] = kiroArchives[target];
  return { url: `https://prod.download.cli.kiro.dev/stable/${KIRO_VERSION}/kirocli-${target}.zip`,
    size, sha256, dir: join(homedir(), '.local', 'bin') };
}

/** The normal CLI package followed by its platform-specific repair package, if available. */
function codexPackages(platform = process.platform, arch = process.arch) {
  const packages = [{ name: '@openai/codex', version: CODEX_VERSION }];
  if (['linux', 'darwin', 'win32'].includes(platform) && ['x64', 'arm64'].includes(arch)) {
    // Match OpenAI's published optionalDependencies alias. The wrapper resolves the
    // globally installed sibling via Node's normal module lookup.
    const target = `${platform}-${arch}`;
    packages.push({ name: `@openai/codex-${target}`, version: `npm:@openai/codex@${CODEX_VERSION}-${target}` });
  }
  return packages;
}

/** install.sh's Linux platform names. Its musl probes, with the musl loader standing in for `ldd /bin/ls`. */
function agyPlatform() {
  const arch = { x64: 'amd64', arm64: 'arm64' }[process.arch];
  if (process.platform !== 'linux' || !arch) return undefined;
  const musl = ['libc.musl-x86_64.so.1', 'libc.musl-aarch64.so.1', 'ld-musl-x86_64.so.1', 'ld-musl-aarch64.so.1']
    .some(name => existsSync(`/lib/${name}`));
  return `linux_${arch}${musl ? '_musl' : ''}`;
}

/** Where agy comes from and goes; tests point it at a local server and directory. */
export const agyRelease = {
  manifests: 'https://antigravity-cli-auto-updater-974169037036.us-central1.run.app/manifests',
  platform: agyPlatform(),
  dir: globalBin,
};

/** What installing `id` puts on this host, when the bridge can install it. */
export function installationOf(id, module) {
  if (id === 'claude') return { kind: 'claude-sdk', version: module.CLAUDE_SDK_VERSION };
  if (id === 'codex') return { kind: 'npm-global', version: CODEX_VERSION, packages: codexPackages() };
  if (id === 'acp:kiro' && process.platform === 'linux' && ['arm64', 'x64'].includes(process.arch)) {
    return { kind: 'kiro-release', version: KIRO_VERSION };
  }
  const cli = cliPackages.get(id);
  if (cli && ['linux', 'darwin', 'win32'].includes(process.platform) && ['arm64', 'x64'].includes(process.arch)) {
    const packages = [cli];
    if (id === 'acp:devin') {
      const target = `${process.platform}-${process.arch}`;
      packages.push({ name: `devin-${target}`, version: `npm:devin@${cli.version}-${target}` });
    }
    return { kind: 'npm-global', version: cli.version, packages };
  }
  if (id === 'acp:pi') {
    return { kind: 'npm-global', version: PI_VERSION,
      packages: [{ name: '@earendil-works/pi-coding-agent', version: PI_VERSION }, { name: 'pi-acp', version: PI_ACP_VERSION }] };
  }
  // The release manifest names the version, so there is none to pin.
  if (id === 'acp:agy' && agyRelease.platform) return { kind: 'agy-release', version: 'latest' };
  return undefined;
}

async function download(url, signal) {
  const response = await fetch(url, { signal });
  if (!response.ok) throw new Error(`Download failed: HTTP ${response.status} from ${new URL(url).host}`);
  return response;
}

// An aborted pipeline can reject before the file's asynchronous open/close completes.
// Wait for the final close before the caller removes its temporary directory.
async function saveDownload(body, path, signal, transform) {
  signal?.throwIfAborted();
  const source = Readable.fromWeb(body);
  const output = createWriteStream(path, { flags: 'wx' });
  const closed = new Promise(resolve => output.once('close', resolve));
  try {
    await pipeline(source, transform, output, { signal });
  } finally {
    output.destroy();
    await closed;
  }
}

// Only the production caller chooses the release; no URLs or paths from RPC.
export async function installKiro(release, { signal, onProgress }) {
  const tail = [];
  const line = text => {
    tail.push(cleanAgentDiagnostic(text));
    if (tail.length > 20) tail.shift();
    onProgress?.({ stage: 'output', manager: 'kiro', text: tail.at(-1) });
  };
  onProgress?.({ stage: 'starting', manager: 'kiro' });
  signal?.throwIfAborted();
  mkdirSync(release.dir, { recursive: true });
  const dir = mkdtempSync(join(release.dir, '.kiro-install-'));
  try {
    const archive = join(dir, 'kiro.zip');
    const response = await download(release.url, signal);
    line(`Downloading Kiro CLI ${KIRO_VERSION}`);
    const hash = createHash('sha256');
    let received = 0, reported = 0;
    await saveDownload(response.body, archive, signal, async function* (chunks) {
      for await (const chunk of chunks) {
        received += chunk.length;
        if (received > release.size) throw new Error('Kiro archive exceeds the published size.');
        hash.update(chunk);
        if (received - reported >= 8 * MB) {
          reported = received;
          line(`Downloaded ${Math.floor(received / MB)}/${Math.ceil(release.size / MB)} MB`);
        }
        yield chunk;
      }
    });
    if (received !== release.size || hash.digest('hex') !== release.sha256) throw new Error('Kiro archive checksum mismatch.');
    const extracted = await runManager({ file: 'unzip', args: [] }, ['-jq', 'kiro.zip', '*/bin/kiro-cli'],
      { cwd: dir, signal, onLine: line });
    if (extracted.code !== 0) return { code: extracted.code, tail };
    const binary = join(dir, 'kiro-cli');
    if (!lstatSync(binary).isFile()) throw new Error('Kiro archive does not contain a regular executable.');
    chmodSync(binary, 0o755);
    const probe = await runManager({ file: binary, args: [] }, ['--version'], { cwd: dir, signal });
    if (probe.code !== 0 || probe.stdout?.match(/\d+\.\d+\.\d+/)?.[0] !== KIRO_VERSION) throw new Error('Kiro CLI version check failed.');
    signal?.throwIfAborted();
    const destination = join(release.dir, 'kiro-cli');
    // Publish on the same filesystem, without overwriting a concurrent install.
    try { linkSync(binary, destination); }
    catch (error) {
      if (error.code === 'EEXIST') throw new Error('An existing kiro-cli must be checked before installing.');
      throw error;
    }
    return { code: 0, tail };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

/** Fetch the manifest, check the payload's SHA-512, take `antigravity` out of a .tar.gz, rename it into place. */
async function installAgy(dataRoot, { signal, onProgress }) {
  const tail = [];
  const line = text => {
    tail.push(text);
    onProgress?.({ stage: 'output', manager: 'agy', text });
  };
  onProgress?.({ stage: 'starting', manager: 'agy' });
  const dir = mkdtempSync(join(tmpdir(), 'dsh-agent-install-'));
  try {
    const { version = 'latest', url, sha512 } = await (await download(`${agyRelease.manifests}/${agyRelease.platform}.json`, signal)).json();
    if (typeof url !== 'string' || !/^[0-9a-f]{128}$/i.test(sha512)) throw new Error('The agy release manifest has no download URL or SHA-512.');
    const response = await download(url, signal);
    const total = Number(response.headers.get('content-length')) || 0;
    const size = received => `${Math.round(received / MB)}${total ? `/${Math.round(total / MB)}` : ''} MB`;
    line(`Downloading agy ${version} (${size(0)})`);
    const payload = join(dir, 'payload');
    const hash = createHash('sha512');
    let received = 0, reported = 0;
    await saveDownload(response.body, payload, signal, async function* (chunks) {
      for await (const chunk of chunks) {
        hash.update(chunk);
        received += chunk.length;
        if (received - reported >= 8 * MB) line(`Downloaded ${size(reported = received)}`);
        yield chunk;
      }
    });
    if (hash.digest('hex') !== sha512.toLowerCase()) {
      line('The download does not match the release checksum; nothing was installed.');
      return { code: 1, tail };
    }
    let binary = payload;
    if (url.includes('.tar.gz')) {
      const extracted = await runManager({ file: 'tar', args: [] }, ['-xzf', 'payload', 'antigravity'], { cwd: dir, signal, onLine: line });
      if (extracted.code !== 0) return { code: extracted.code, tail };
      binary = join(dir, 'antigravity');
    }
    signal?.throwIfAborted();
    mkdirSync(agyRelease.dir, { recursive: true });
    const staged = join(agyRelease.dir, `.agy-${process.pid}`);
    try {
      copyFileSync(binary, staged);
      chmodSync(staged, 0o755);
      renameSync(staged, join(agyRelease.dir, 'agy'));
    } finally {
      rmSync(staged, { force: true });
    }
    // A receipt belongs to the installed file, not merely its name. An
    // older or externally replaced Antigravity is never guessed to be ours.
    if (agyRelease.dir === globalBin) {
      try {
        const fingerprint = managedAgyFingerprint();
        if (fingerprint) {
          mkdirSync(dataRoot, { recursive: true });
          const record = join(dataRoot, 'pocket-managed-agy.json');
          const stagedRecord = join(dataRoot, `.pocket-managed-agy-${process.pid}`);
          try {
            writeFileSync(stagedRecord, JSON.stringify(fingerprint), { flag: 'wx', mode: 0o600 });
            renameSync(stagedRecord, record);
          } finally {
            rmSync(stagedRecord, { force: true });
          }
        }
      } catch { /* A failed receipt means the executable remains unmanaged. */ }
    }
    line(`Installed agy ${version}.`);
    return { code: 0, tail };
  } catch (error) {
    if (!signal?.aborted) line(cleanAgentDiagnostic([error.message, error.cause?.message].filter(Boolean).join(': ')));
    return { code: null, tail };
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

/** `verify()` detects the backend again; an install only counts once detection finds it. */
export async function installAgent(id, module, dataRoot, { signal, onProgress, verify }) {
  const spec = installationOf(id, module);
  if (!spec) return { ok: false, tail: ['Unsupported agent installation.'] };
  const manager = spec.kind === 'agy-release' ? 'agy' : spec.kind === 'kiro-release' ? 'kiro' : 'npm';
  try {
    if (id === 'claude') return await installClaudeSdk(dataRoot, spec.version, { signal, onProgress, verify });
    // Start with the same layout as npm install -g @openai/codex. Some npm
    // versions skip a failed optional download and still report success.
    const repairable = (id === 'codex' || id === 'acp:devin') && spec.packages.length > 1;
    const install = packages => installPackages(packages, { global: true, signal, onProgress });
    let result;
    if (manager === 'agy') result = await installAgy(dataRoot, { signal, onProgress });
    else if (manager === 'kiro') result = await installKiro(kiroRelease(), { signal, onProgress });
    else result = await install(repairable ? spec.packages.slice(0, 1) : spec.packages);
    let detected = result.code === 0 && !signal?.aborted ? await verify() : undefined;
    if (repairable && detected && !detected.installed && detected.hint !== 'detection timed out' && !signal?.aborted) {
      // Require the exact native alias on retry so registry failures are
      // visible to the package manager's normal retry and mirror policy.
      onProgress?.({ stage: 'output', manager, text: `Checking ${id === 'codex' ? 'Codex' : 'Devin'} failed. Installing ${spec.packages[1].name}.` });
      result = await install(spec.packages);
      detected = result.code === 0 && !signal?.aborted ? await verify() : undefined;
    }
    let ok = detected?.installed === true;
    if (detected && !ok) result.tail.push(cleanAgentDiagnostic(detected.hint ?? 'The installed command was not found on this host.'));
    if (signal?.aborted) {
      ok = false;
      result.tail.push('Agent installation was cancelled.');
    }
    onProgress?.({ stage: ok ? 'complete' : 'failed', manager });
    return ok ? { ok: true } : { ok: false, tail: result.tail.slice(-20) };
  } catch (error) {
    onProgress?.({ stage: 'failed', manager });
    return { ok: false, tail: [cleanAgentDiagnostic(error.message)] };
  }
}
