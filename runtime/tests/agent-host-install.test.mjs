// Real hub and child processes with fake npm and a local agy release server; no downloads or agents.
import assert from 'node:assert/strict';
import { execFile, execFileSync } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdtempSync, mkdirSync, readdirSync, readFileSync, rmSync, symlinkSync, writeFileSync } from 'node:fs';
import { createServer } from 'node:http';
import { tmpdir } from 'node:os';
import { delimiter, join } from 'node:path';
import { promisify } from 'node:util';
import { test } from 'node:test';

const run = promisify(execFile);
const hubUrl = new URL('../agent-host/lib/agents/hub.js', import.meta.url).href;
const bridgeHubUrl = new URL('../bridge/dsh-go-bridge/lib/agents/hub.js', import.meta.url).href;
const diagnosticLogUrl = new URL('../agent-host/lib/diagnostic-log.js', import.meta.url).href;
const WINDOWS = process.platform === 'win32';
// The system tar the installer runs; GNU tar also needs gzip on the fixture PATH.
const systemTools = WINDOWS ? [join(process.env.SystemRoot ?? 'C:\\Windows', 'System32', 'tar.exe')]
  : ['tar', 'gzip'].map(name => process.env.PATH.split(delimiter).map(dir => join(dir, name)).find(existsSync));
const fakeManager = `
const fs = require('node:fs');
const path = require('node:path');
const args = process.argv.slice(2);
const root = process.env.FIXTURE_ROOT;
const name = process.env.MANAGER_NAME || 'npm';
fs.appendFileSync(path.join(root, 'calls'), JSON.stringify({name,args}) + '\\n');
if (args[0] === 'config') {
  console.log(args.at(-1) === 'registry' ? 'https://registry.npmjs.org/' : 'undefined');
  return;
}
if (args[0] === 'root') { console.log(path.join(root, 'global', 'node_modules')); return; }
const native = '@openai/codex-' + process.env.FIXTURE_PLATFORM + '-' + process.env.FIXTURE_ARCH;
const nativeSpec = native + '@npm:@openai/codex@0.179.0-' + process.env.FIXTURE_PLATFORM + '-' + process.env.FIXTURE_ARCH;
const commands = { '@openai/codex':'codex', '@earendil-works/pi-coding-agent':'pi', 'pi-acp':'pi-acp',
  'perchai-cli':'perch', 'opencode-ai':'opencode', '@qwen-code/qwen-code':'qwen', devin:'devin' };
const packages = args.filter(arg => Object.keys(commands).some(pkg => arg.startsWith(pkg + '@')));
const id = commands[packages[0]?.slice(0, packages[0].lastIndexOf('@'))];
if (process.env.STUBBORN) {
  process.on('SIGTERM', () => {});
  fs.writeFileSync(path.join(root, id + '.pid'), String(process.pid));
  console.log('ready:' + id);
  setInterval(() => {}, 1000);
  return;
}
console.log('package:' + id);
if (id === 'codex' && args.includes(nativeSpec)) {
  if (process.env.NATIVE_NETWORK_ERROR && !args.includes('--registry=https://registry.npmmirror.com/')) {
    console.error('npm error code ETIMEDOUT');
    console.error('npm error native artifact request timed out');
    process.exitCode = 1;
    return;
  }
  const dir = path.join(root, 'global', 'node_modules', native);
  fs.mkdirSync(dir, {recursive:true});
  fs.writeFileSync(path.join(dir, 'package.json'), '{}');
}
if (process.env.EXTRA_OUTPUT) console.log(process.env.EXTRA_OUTPUT);
for (const spec of packages) {
  const split = spec.lastIndexOf('@');
  const pkg = spec.slice(0, split), version = spec.slice(split + 1);
  if (process.env.SKIP_PACKAGE === pkg) continue;
  const dir = path.join(root, 'global', 'node_modules', pkg);
  fs.mkdirSync(dir, {recursive:true});
  fs.writeFileSync(path.join(dir, 'package.json'), JSON.stringify({name:pkg,version}));
  const command = commands[pkg];
  if (process.env.SKIP_COMMAND === command) continue;
  fs.writeFileSync(path.join(root, 'bin', command + (process.platform === 'win32' ? '.cmd' : '')), '', {mode:0o755});
}
`;

async function fixture(body, options = {}) {
  const root = mkdtempSync(join(tmpdir(), 'agent-install-'));
  try {
    const bin = join(root, 'bin');
    const nodeBin = join(root, 'node', 'bin');
    const cli = join(root, 'node', 'lib', 'node_modules', 'npm', 'bin');
    mkdirSync(bin, { recursive: true });
    mkdirSync(nodeBin, { recursive: true });
    mkdirSync(cli, { recursive: true });
    writeFileSync(join(root, 'calls'), '');
    const node = join(nodeBin, WINDOWS ? 'node.exe' : 'node');
    symlinkSync(process.execPath, node);
    writeFileSync(join(cli, 'npm-cli.js'), fakeManager);
    if (options.agy) {
      for (const tool of systemTools) symlinkSync(tool, join(bin, tool.split(/[\\/]/).at(-1)));
      mkdirSync(join(root, 'tmp'));
    }
    const script = `
      process.execPath = ${JSON.stringify(node)};
      const fs = await import('node:fs');
      const {join} = await import('node:path');
      const {AgentHub} = await import(${JSON.stringify(options.bridge ? bridgeHubUrl : hubUrl)});
      const {createDiagnosticLog} = await import(${JSON.stringify(diagnosticLogUrl)});
      const root = ${JSON.stringify(root)}, bin = ${JSON.stringify(bin)}, agyDir = join(root,'install');
      ${options.agy ? `const {agyRelease} = await import(${JSON.stringify(new URL('agent-install.js', options.bridge ? bridgeHubUrl : hubUrl).href)});
        Object.assign(agyRelease,{manifests:${JSON.stringify(`${options.agy}/manifests`)},platform:'test',dir:agyDir});` : ''}
      const command = name => join(bin, name + (process.platform === 'win32' ? '.cmd' : ''));
      let releaseOld, enteredOld;
      const oldEntered = new Promise(resolve => { enteredOld = resolve; });
      let firstCodex = true;
      const backend = id => ({
        id, descriptor:{label:id},
        async detect() {
          if (id === 'codex' && process.env.OLD_DETECT && firstCodex) {
            firstCodex = false;
            return new Promise(resolve => { releaseOld = resolve; enteredOld(); });
          }
          const name = id === 'acp:pi' ? 'pi-acp' : id === 'acp:kiro' ? 'kiro-cli' : id.replace(/^acp:/,'');
          const nativeInstalled = id !== 'codex' || !process.env.REQUIRE_NATIVE || fs.existsSync(join(
            root, 'global', 'node_modules', '@openai/codex-' + process.platform + '-' + process.arch, 'package.json'));
          const installed = nativeInstalled && fs.existsSync(name === 'agy' ? join(agyDir,'agy') : command(name));
          const version = !installed || process.env.BROKEN_LAUNCHER === name ? undefined : id === 'codex' ? '0.179.0' : '1.2.3';
          return {installed, version};
        },
        async open() {throw new Error('installation must not open a session');},
      });
      const diagnostics = [];
      const specs = [];
      const dataRoot = join(root,'data');
      const diagnosticLog = createDiagnosticLog(dataRoot,{debug:line=>diagnostics.push(line),warn:line=>diagnostics.push(line)});
      const hub = new AgentHub({dataRoot,logger:diagnosticLog,load:async()=>({
        CLAUDE_SDK_VERSION:'0.3.346',claudeBackend:backend('claude'),codexBackend:backend('codex'),
        ACP_PRESETS:[{key:'pi',label:'Pi',command:'pi-acp'},{key:'agy',label:'Antigravity'},
          ...['perch','opencode','qwen','devin','kiro'].map(key=>({key,label:key,command:key === 'kiro' ? 'kiro-cli' : key, versionArgs:['--version']}))],
        createAcpBackend:spec=>{specs.push(spec);return backend('acp:'+spec.key);},
        useClaudeSdkModule(){},
      })});
      try {${body}} finally {await hub.dispose();await diagnosticLog.close();}
    `;
    const { stdout } = await run(process.execPath, ['--input-type=module', '-e', script], {
      timeout: 20_000,
      env: {
        ...Object.fromEntries(Object.entries(process.env).filter(([key]) => key.toUpperCase() !== 'PATH')),
        HOME: root, DSH_HOME: join(root, 'dsh'), CODEX_HOME: join(root, 'codex'), CODEX_EXECUTABLE: '',
        PI_ACP_PI_COMMAND: '', DSH_GO_DIRECT_ROOTFS: options.direct ? root : '', DSH_GO_CHROOT: '',
        PATH: bin, FIXTURE_ROOT: root, FIXTURE_PLATFORM: process.platform, FIXTURE_ARCH: process.arch,
        NATIVE_NETWORK_ERROR: options.nativeNetworkError ? '1' : '', REQUIRE_NATIVE: options.requireNative ? '1' : '',
        SKIP_PACKAGE: options.skipPackage ?? '', SKIP_COMMAND: options.skipCommand ?? '',
        STUBBORN: options.stubborn ? '1' : '', OLD_DETECT: options.oldDetect ? '1' : '',
        EXTRA_OUTPUT: options.output ?? '',
        ...(options.agy ? Object.fromEntries(['TMPDIR', 'TMP', 'TEMP'].map(name => [name, join(root, 'tmp')])) : {}),
      },
    });
    const calls = readFileSync(join(root, 'calls'), 'utf8').trim().split('\n').filter(Boolean).map(line => JSON.parse(line));
    return { ...JSON.parse(stdout.trim()), calls };
  } finally { rmSync(root, { recursive: true, force: true }); }
}

test('missing Codex and Pi advertise their fixed installation versions', async () => {
  const { rows } = await fixture('console.log(JSON.stringify({rows:await hub.list()}));');
  assert.equal(rows.find(row => row.id === 'codex').install.version, '0.179.0');
  assert.equal(rows.find(row => row.id === 'acp:pi').install.version, '1.10.0');
});

const officialCodexTarget = ['linux', 'darwin', 'win32'].includes(process.platform) && ['x64', 'arm64'].includes(process.arch);
for (const bridge of [false, true]) {
  const host = bridge ? bridgeHubUrl : hubUrl;
  const label = bridge ? 'bridge' : 'agent host';
  test(`Direct installs in the guest prefix and discovers an existing Codex without which (${label})`,
    { skip: process.platform !== 'linux' }, async () => {
      const result = await fixture(`
        const installed = await hub.install('codex');
        const legacy = join(root, 'opt/dsh-app/direct/bin');
        fs.mkdirSync(legacy, {recursive:true});
        process.env.PATH = legacy;
        const {codexBackend} = await import(${JSON.stringify(new URL('../vendor/agent-backends/agent-backends.mjs', host).href)});
        const detect = () => codexBackend.detect({cwd:root,debug(){},locale:()=> 'en'});
        const file = join(legacy,'codex');
        fs.writeFileSync(file, "#!/bin/sh\\necho 'codex-cli 0.179.0'\\n", {mode:0o644});
        const before = await detect();
        fs.chmodSync(file,0o755);
        console.log(JSON.stringify({root,installed,before,after:await detect()}));
      `, { bridge, direct: true });
      assert.equal(result.installed.ok, true);
      const args = result.calls.find(call => call.args[0] === 'install').args;
      assert.ok(args.includes('--prefix'));
      assert.equal(args[args.indexOf('--prefix') + 1], join(result.root, 'usr/local'));
      assert.equal(result.before.installed, false);
      assert.equal(result.after.installed, true);
      assert.equal(result.after.version, '0.179.0');
    });

  test(`bundled ACP packages install at the advertised pins and failed probes stay retryable (${label})`,
    { skip: !officialCodexTarget }, async () => {
      const specs = { perch: ['perchai-cli','2.4.155'], opencode: ['opencode-ai','1.19.6'],
        qwen: ['@qwen-code/qwen-code','0.31.1'], devin: ['devin','3000.18.2'] };
      const result = await fixture(`
        const before = await hub.list();
        const stages = {}, results = {};
        for (const name of ${JSON.stringify(Object.keys(specs))}) {
          const events = stages[name] = [];
          results[name] = await hub.install('acp:'+name,e => events.push(e.stage));
        }
        const after = await hub.list();
        process.env.BROKEN_LAUNCHER = 'devin';
        const broken = await hub.install('acp:devin');
        const retry = (await hub.list()).find(b => b.id === 'acp:devin');
        delete process.env.BROKEN_LAUNCHER;
        const recovered = (await hub.list({refresh:true})).find(b => b.id === 'acp:devin');
        const {installationOf} = await import(${JSON.stringify(new URL('agent-install.js', host).href)});
        console.log(JSON.stringify({before,after,results,stages,broken,retry,recovered,custom:installationOf('acp:custom-devin',{})}));
      `, { bridge });
      for (const [name, [pkg,version]] of Object.entries(specs)) {
        const id = 'acp:' + name;
        assert.deepEqual(result.before.find(row => row.id === id).install, {kind:'npm-global',version});
        assert.ok(result.calls.some(call => call.args[0] === 'install' && call.args.includes(`${pkg}@${version}`)));
        assert.equal(result.results[name].ok, true, JSON.stringify(result.results[name]));
        assert.equal(result.stages[name].at(-1), 'complete');
        const row = result.after.find(row => row.id === id);
        assert.equal(row.installed, true);
        assert.equal(row.install, undefined);
      }
      assert.equal(result.custom, undefined);
      assert.equal(result.broken.ok, false);
      assert.equal(result.retry.installed, false);
      assert.equal(result.retry.install.version, specs.devin[1]);
      assert.equal(result.recovered.installed, true);
      const target = `${process.platform}-${process.arch}`;
      assert.ok(result.calls.some(call => call.args.includes(`devin-${target}@npm:devin@${specs.devin[1]}-${target}`)));
    });

  test(`Kiro verifies the local archive and executable before publishing without overwrite (${label})`,
    { skip: process.platform !== 'linux' }, async t => {
      const { installKiro, installationOf } = await import(new URL('agent-install.js', host));
      const root = mkdtempSync(join(tmpdir(), 'kiro-install-'));
      t.after(() => rmSync(root, {recursive:true,force:true}));
      const dir = join(root, 'bin');
      const archive = join(root, 'test.zip');
      const { version } = installationOf('acp:kiro', {});
      const release = value => {
        execFileSync('python3', ['-I', '-c', [
          'import sys, zipfile',
          'with zipfile.ZipFile(sys.argv[1], "w") as z:',
          '    z.writestr("kirocli/bin/kiro-cli", sys.argv[2])',
          '    z.writestr("kirocli/install.sh", "exit 1")',
        ].join('\n'), archive, `#!/bin/sh\necho "kiro-cli ${value}"\n`]);
        const bytes = readFileSync(archive);
        return {dir, url:'data:application/zip;base64,' + bytes.toString('base64'),
          size:bytes.length, sha256:createHash('sha256').update(bytes).digest('hex')};
      };
      const good = release(version);
      await assert.rejects(installKiro({...good,sha256:'0'.repeat(64)}, {}), /checksum mismatch/);
      await assert.rejects(installKiro({...good,size:good.size - 1}, {}), /exceeds/);
      await assert.rejects(installKiro(release('0.0.1'), {}), /version check/);
      assert.deepEqual(readdirSync(dir), []);
      assert.equal((await installKiro(good, {})).code, 0);
      await assert.rejects(installKiro(good, {}), /existing kiro-cli/);
      assert.deepEqual(readdirSync(dir), ['kiro-cli']);
      assert.equal(execFileSync(join(dir,'kiro-cli'), ['--version'], {encoding:'utf8'}).trim(), `kiro-cli ${version}`);
    });

  test(`Kiro cancelled during a partial loopback download installs nothing and closes the connection (${label})`,
    { skip: process.platform !== 'linux' }, async t => {
      const { installKiro, installationOf } = await import(new URL('agent-install.js', host));
      const root = mkdtempSync(join(tmpdir(), 'kiro-cancel-'));
      const dir = join(root, 'bin');
      const bytes = Buffer.alloc(64 * 1024, 1);
      let connection, requested;
      const requestSeen = new Promise(resolve => { requested = resolve; });
      const closed = new Promise(resolve => {
        // Hold the response open after a partial body, so only the abort can end it.
        connection = createServer((request, response) => {
          response.writeHead(200, { 'content-type': 'application/zip', 'content-length': bytes.length });
          response.write(bytes.subarray(0, 1024));
          requested();
          response.once('close', resolve);
        });
      });
      await new Promise(resolve => connection.listen(0, '127.0.0.1', resolve));
      t.after(() => { connection.closeAllConnections(); connection.close(); rmSync(root, {recursive:true,force:true}); });
      const release = { dir, url: `http://127.0.0.1:${connection.address().port}/kiro.zip`,
        size: bytes.length, sha256: createHash('sha256').update(bytes).digest('hex') };
      assert.ok(installationOf('acp:kiro', {}).version);
      const controller = new AbortController();
      let downloading = false;
      const installing = installKiro(release, {
        signal: controller.signal,
        onProgress: event => {
          if (!event.text?.startsWith('Downloading')) return;
          downloading = true;
          // Abort once the body is in flight, not before the request starts.
          requestSeen.then(() => setTimeout(() => controller.abort(), 20));
        },
      });
      const outcome = await Promise.race([
        installing.then(() => 'settled', error => error),
        new Promise(resolve => setTimeout(() => resolve('timeout'), 10_000).unref()),
      ]);
      assert.equal(downloading, true, 'the download never started');
      assert.notEqual(outcome, 'timeout', 'cancellation did not settle the install');
      assert.equal(outcome?.name, 'AbortError', String(outcome));
      assert.equal(await Promise.race([closed.then(() => 'closed'),
        new Promise(resolve => setTimeout(() => resolve('open'), 5_000).unref())]), 'closed');
      assert.deepEqual(existsSync(dir) ? readdirSync(dir) : [], []);
    });

  test(`Codex repairs a skipped native dependency and retries its download (${bridge ? 'bridge' : 'agent host'})`,
    { skip: !officialCodexTarget }, async () => {
      const result = await fixture(`
        const stages=[];
        const result=await hub.install('codex', event=>stages.push(event.stage));
        console.log(JSON.stringify({result,stages,rows:await hub.list()}));
      `, { bridge, nativeNetworkError: true, requireNative: true });
      assert.equal(result.result.ok, true, JSON.stringify(result.result));
      assert.equal(result.rows.find(row => row.id === 'codex').installed, true);
      const artifact = `@openai/codex-${process.platform}-${process.arch}@npm:@openai/codex@0.179.0-${process.platform}-${process.arch}`;
      const calls = result.calls.filter(call => call.args[0] === 'install');
      assert.equal(calls.length, 3);
      assert.ok(calls.every(call => call.args.includes('@openai/codex@0.179.0')));
      assert.equal(calls[0].args.includes(artifact), false);
      assert.ok(calls.slice(1).every(call => call.args.includes(artifact)));
      assert.ok(calls[2].args.includes('--registry=https://registry.npmmirror.com/'));
      assert.ok(result.stages.includes('retrying'));
      assert.equal(result.stages.at(-1), 'complete');
    });
}

test('per-backend installs coalesce requests and isolate progress while refreshing detection', async () => {
  const result = await fixture(`
    const before = await hub.list();
    const a=[],b=[],p=[];
    const results = await Promise.all([
      hub.install('codex',e=>a.push(e)),hub.install('codex',e=>b.push(e)),hub.install('acp:pi',e=>p.push(e)),
    ]);
    console.log(JSON.stringify({before,results,a,b,p,after:await hub.list()}));
  `);
  assert.ok(result.results.every(value => value.ok), JSON.stringify(result.results));
  const installs = result.calls.filter(call => call.args[0] === 'install');
  assert.equal(installs.length, 2);
  assert.ok(installs.every(call => call.args.includes('--global')));
  const codex = installs.find(call => call.args.includes('@openai/codex@0.179.0'));
  assert.ok(codex.args.includes('--include=optional'));
  assert.equal(codex.args.some(arg => arg.startsWith('@openai/codex-')), false);
  assert.ok(installs.some(call => call.args.includes('@earendil-works/pi-coding-agent@1.10.0') && call.args.includes('pi-acp@0.0.36')));
  assert.ok(installs.every(call => !call.args.includes('--omit=optional')));
  assert.ok(result.a.some(e => e.text === 'package:codex'));
  assert.ok(result.b.some(e => e.text === 'package:codex'));
  assert.ok(result.p.some(e => e.text === 'package:pi'));
  assert.ok(result.a.every(e => e.text !== 'package:pi'));
  assert.ok(result.p.every(e => e.text !== 'package:codex'));
  assert.ok([result.a, result.b, result.p].every(events => events.at(-1).stage === 'complete'));
  assert.ok(result.after.filter(row => ['codex', 'acp:pi'].includes(row.id)).every(row => row.installed && row.install === undefined));
});

for (const bridge of [false, true]) test(`${bridge ? 'bridge' : 'host'} coalesced installation output reaches the diagnostic logger once without credentials`, async () => {
  const output = 'install detail: Bearer synthetic-install-token; npm_synthetic_key; https://example.invalid/private?token=synthetic-url-token';
  const result = await fixture(`
    const first=[],second=[];
    const results=await Promise.all([
      hub.install('codex',event=>first.push(event)),hub.install('codex',event=>second.push(event)),
    ]);
    await diagnosticLog.close();
    const disk=fs.readFileSync(join(dataRoot,'logs','agent-host.log'),'utf8');
    console.log(JSON.stringify({results,first,second,diagnostics,disk}));
  `, { output, bridge });
  assert.ok(result.results.every(value => value.ok));
  const lines = result.diagnostics.filter(line => line.includes('install detail:'));
  assert.equal(lines.length, 1, 'one install job emits each output line once, regardless of observers');
  assert.equal(result.disk.match(/install detail:/g)?.length, 1);
  for (const line of [...lines, result.disk, ...result.first.map(event => event.text ?? ''), ...result.second.map(event => event.text ?? '')]) {
    for (const secret of ['synthetic-install-token', 'npm_synthetic_key', 'synthetic-url-token', '/private']) {
      assert.equal(line.includes(secret), false);
    }
  }
  assert.match(lines[0], /https:\/\/example\.invalid/);
});

test('disposing settles every backend install after its child exits', async () => {
  const { outcomes, alive } = await fixture(`
    let ready, count=0;
    const started=new Promise(resolve=>{ready=resolve;});
    const progress=e=>{if(e.text?.startsWith('ready:')&&++count===2)ready();};
    const jobs=[hub.install('codex',progress),hub.install('acp:pi',progress)];
    await started;
    await hub.dispose();
    const outcomes=await Promise.all(jobs);
    const alive=['codex','pi'].map(id=>{
      const pid=Number(fs.readFileSync(join(root,id+'.pid'),'utf8'));
      try {process.kill(pid,0);return true;} catch(error) {if(error.code==='ESRCH')return false;throw error;}
    });
    console.log(JSON.stringify({outcomes,alive}));
  `, { stubborn: true });
  assert.deepEqual(alive, [false, false]);
  assert.ok(outcomes.every(result => result.ok === false));
});

for (const bridge of [false, true]) {
  test(`${bridge ? 'bridge' : 'host'}: cancellation during final detection cannot report installation success`, async () => {
    const { result, stages } = await fixture(`
      const stages=[];
      const installing=hub.install('codex',event=>stages.push(event.stage));
      await oldEntered;
      const disposed=hub.dispose();
      releaseOld({installed:true});
      const result=await installing;
      await disposed;
      console.log(JSON.stringify({result,stages}));
    `, { oldDetect: true, bridge });
    assert.deepEqual({ok:result.ok,stage:stages.at(-1)}, {ok:false,stage:'failed'});
    assert.match(result.tail.join('\n'), /cancelled/);
  });
}

for (const bridge of [false, true]) {
  test(`${bridge ? 'bridge' : 'host'}: a successful install still fails when detection cannot find the command`, async () => {
    const { result, stages } = await fixture(`
      const stages=[];
      const result=await hub.install('codex',event=>stages.push(event.stage));
      console.log(JSON.stringify({result,stages}));
    `, { skipCommand: 'codex', bridge });
    assert.equal(result.ok, false);
    assert.equal(stages.at(-1), 'failed');
    assert.match(result.tail.join('\n'), /not found/i);
  });
}

const AGY_BODY = '#!/bin/sh\necho agy\n';
let agyArchive;
/** A .tar.gz holding `antigravity`, as the release archives do. */
function agyFixtureArchive() {
  if (agyArchive) return agyArchive;
  const dir = mkdtempSync(join(tmpdir(), 'agy-archive-'));
  try {
    writeFileSync(join(dir, 'antigravity'), AGY_BODY);
    execFileSync(systemTools[0], ['-czf', 'agy.tar.gz', 'antigravity'], { cwd: dir });
    return agyArchive = readFileSync(join(dir, 'agy.tar.gz'));
  } finally { rmSync(dir, { recursive: true, force: true }); }
}

/** Serves the test platform's manifest; `archive` answers the download. */
async function agyServer(t, { sha512, archive = (response, bytes) => response.end(bytes) } = {}) {
  const bytes = agyFixtureArchive();
  const server = createServer((request, response) => {
    if (request.url === '/manifests/test.json') {
      response.end(JSON.stringify({ version: '9.9.9', url: `${base}/cli_test.tar.gz`, sha512: sha512 ?? createHash('sha512').update(bytes).digest('hex') }));
    } else if (request.url === '/cli_test.tar.gz') archive(response, bytes);
    else response.writeHead(404).end();
  });
  await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
  const base = `http://127.0.0.1:${server.address().port}`;
  t.after(() => { server.closeAllConnections(); server.close(); });
  return base;
}

const installAgy = `
  const stages=[], lines=[];
  const result=await hub.install('acp:agy',event=>{stages.push(event.stage);if(event.text)lines.push(event.text);});
  const installed=fs.existsSync(agyDir)?fs.readdirSync(agyDir):[];
  const file=installed.includes('agy')?{body:fs.readFileSync(join(agyDir,'agy'),'utf8'),mode:fs.statSync(join(agyDir,'agy')).mode&0o777}:undefined;
  const row=(await hub.list()).find(row=>row.id==='acp:agy');
  console.log(JSON.stringify({result,stages,lines,installed,file,row,temp:fs.readdirSync(join(root,'tmp'))}));
`;

for (const bridge of [false, true]) {
  const name = bridge ? 'bridge' : 'host';

  test(`${name} agy installs the checked release binary and detection finds it`, async t => {
    const r = await fixture(installAgy, { bridge, agy: await agyServer(t) });
    assert.deepEqual(r.result, { ok: true });
    assert.equal(r.stages.at(-1), 'complete');
    assert.match(r.lines[0], /^Downloading agy 9\.9\.9 /);
    assert.deepEqual(r.installed, ['agy']);
    assert.equal(r.file.body, AGY_BODY);
    if (!WINDOWS) assert.equal(r.file.mode, 0o755);
    assert.deepEqual(r.temp, []);
    assert.equal(r.row.installed, true);
  });

  test(`${name} agy installs nothing when the download does not match the manifest checksum`, async t => {
    const r = await fixture(installAgy, { bridge, agy: await agyServer(t, { sha512: '0'.repeat(128) }) });
    assert.equal(r.result.ok, false);
    assert.equal(r.stages.at(-1), 'failed');
    assert.match(r.result.tail.join('\n'), /checksum/);
    assert.deepEqual([r.installed, r.temp], [[], []]);
  });

  test(`${name} agy download HTTP error fails with its status`, async t => {
    const r = await fixture(installAgy, { bridge, agy: await agyServer(t, { archive: response => response.writeHead(503).end() }) });
    assert.equal(r.result.ok, false);
    assert.equal(r.stages.at(-1), 'failed');
    assert.match(r.result.tail.at(-1), /^Download failed: HTTP 503 from 127\.0\.0\.1:\d+$/);
    assert.deepEqual([r.installed, r.temp], [[], []]);
  });

  test(`${name} agy cancelled mid-download installs nothing and removes the download`, async t => {
    const agy = await agyServer(t, { archive: (response, bytes) => {
      response.writeHead(200, { 'content-length': bytes.length }).write(bytes.subarray(0, 16));
    } });
    const r = await fixture(`
      // This fixture runs in a private child. Keep open pending through cancellation,
      // and assert the install does not settle until the writer really closes.
      const {syncBuiltinESMExports}=await import('node:module');
      const {basename}=await import('node:path');
      const original=fs.default.createWriteStream;
      let opened, releaseOpen, closed=false;
      const opening=new Promise(resolve=>{opened=resolve;});
      fs.default.createWriteStream=(file,options)=>{
        if (basename(file) !== 'payload') return original(file,options);
        const output=original(file,{...options,fs:{
          ...fs.default,
          open(...args){releaseOpen=()=>fs.open(...args);opened();}
        }});
        output.once('close',()=>{closed=true;});
        return output;
      };
      syncBuiltinESMExports();
      let downloading; const started=new Promise(resolve=>{downloading=resolve;});
      const stages=[];
      const installing=hub.install('acp:agy',event=>{stages.push(event.stage);if(event.text?.startsWith('Downloading'))downloading();});
      await started;
      await opening;
      const disposing=hub.dispose();
      setImmediate(releaseOpen);
      await disposing;
      const result=await installing;
      console.log(JSON.stringify({result,stages,closed,installed:fs.existsSync(agyDir),temp:fs.readdirSync(join(root,'tmp'))}));
    `, { bridge, agy });
    assert.equal(r.closed, true);
    assert.equal(r.result.ok, false);
    assert.equal(r.stages.at(-1), 'failed');
    assert.match(r.result.tail.join('\n'), /cancelled/);
    assert.deepEqual([r.installed, r.temp], [false, []]);
  });
}

for (const bridge of [false, true]) test(`Pi rechecks both commands on a cached hit and can repair a partial install (${bridge ? 'bridge' : 'host'})`, async () => {
  const { before, missing, repaired, after } = await fixture(`
    const pi = async opts => (await hub.list(opts)).find(row => row.id === 'acp:pi');
    await hub.install('acp:pi');
    const before = await pi();
    fs.unlinkSync(command('pi'));
    const missing = await pi({only: []});
    const repaired = await hub.install('acp:pi');
    console.log(JSON.stringify({before,missing,repaired,after:await pi()}));
  `, { bridge });
  assert.equal(before.installed, true);
  assert.equal(missing.installed, false);
  assert.equal(missing.install.version, '1.10.0');
  assert.equal(repaired.ok, true);
  assert.equal(after.installed, true);
});

for (const bridge of [false, true]) test(`Pi adapter receives the resolved pi executable without overriding an explicit command (${bridge ? 'bridge' : 'host'})`, async () => {
  const { resolved, custom, expected } = await fixture(`
    fs.writeFileSync(join(bin, 'pi'), '', {mode:0o755});
    await hub.list({only:['acp:pi']});
    const piSpec = specs.find(spec => spec.key === 'pi');
    const resolved = { ...piSpec.env };
    process.env.PI_ACP_PI_COMMAND = '/custom/pi';
    const custom = { ...piSpec.env };
    console.log(JSON.stringify({resolved,custom,expected:join(bin,'pi')}));
  `, { bridge });
  assert.deepEqual(resolved, { PI_ACP_PI_COMMAND: expected });
  assert.deepEqual(custom, {});
});

for (const bridge of [false, true]) test(`Pi adapter maps a direct-runtime rootfs path to the chroot guest path (${bridge ? 'bridge' : 'host'})`, { skip: WINDOWS }, async () => {
  const { resolved, expected } = await fixture(`
    const direct = join(root, 'rootfs', 'opt', 'dsh-app', 'direct', 'bin');
    fs.mkdirSync(direct, {recursive:true});
    fs.writeFileSync(join(direct, 'pi'), '', {mode:0o755});
    process.env.PATH = direct + ':' + process.env.PATH;
    process.env.DSH_GO_DIRECT_ROOTFS = join(root, 'rootfs');
    process.env.DSH_GO_CHROOT = '1';
    await hub.list({only:['acp:pi']});
    const resolved = { ...specs.find(spec => spec.key === 'pi').env };
    console.log(JSON.stringify({resolved,expected:'/opt/dsh-app/direct/bin/pi'}));
  `, { bridge });
  assert.deepEqual(resolved, { PI_ACP_PI_COMMAND: expected });
});
