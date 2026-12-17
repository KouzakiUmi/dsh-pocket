import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:net';
import { mkdtemp, mkdir, writeFile, rm } from 'node:fs/promises';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { fileURLToPath } from 'node:url';

// DSH_PREFIX=<installed Pocket Core prefix> node runtime/tests/pocket-session-gateway-live.mjs
// Uses temporary state and loopback only; no model requests or real credentials.
const base = process.env.DSH_PREFIX;
assert.ok(base, 'DSH_PREFIX is required');
const bridgeFile = fileURLToPath(new URL('../bridge/dsh-go-bridge/lib/index.js', import.meta.url));
const dsh = join(base, 'node_modules/@deepseek-ai/dsh/lib/bin.js');
const root = await mkdtemp(join(tmpdir(), 'pocket-rc4-session-'));
const reserve = createServer().listen(0, '127.0.0.1');
await once(reserve,'listening');
const port = reserve.address().port;
await new Promise(resolve => reserve.close(resolve));
const origin = `http://127.0.0.1:${port}`;
const patch = join(root, 'patch.json');
await mkdir(join(root,'profiles'));
await writeFile(patch, JSON.stringify([{insert:[{id:'pocket-bridge-smoke',name:bridgeFile}]}]));
const env={HOME:root,DSH_HOME:root, DSH_ROOT_NO_COMPANION:'1',DSH_TELEMETRY_DISABLED:'1',PATH:process.env.PATH};
const signal = AbortSignal.timeout(30000);
let child, seq=0, captured='';
async function stop() {
  if (!child || child.exitCode !== null || child.signalCode !== null) return;
  const exited = once(child,'exit');
  child.kill('SIGTERM');
  const timer=setTimeout(()=>child.kill('SIGKILL'),4500);
  try { await exited; } finally { clearTimeout(timer); }
}
async function launch() {
  child=spawn(process.execPath,[dsh,'web','--patch',patch,'--host','127.0.0.1','--port',String(port),'--no-open'],{env,cwd:root,stdio:['ignore','pipe','pipe']});
  captured='';
  const token=await new Promise((resolve,reject)=>{
    signal.addEventListener('abort',()=>reject(new Error('startup timeout')),{once:true});
    child.once('error',reject);
    child.once('exit',n=>reject(new Error('host exited '+n)));
    const observe=c=>{captured+=c;const token=captured.match(/token=([\w-]+)/)?.[1]; if(token)resolve(token);};
    child.stdout.on('data',observe);child.stderr.on('data',observe);
  });
  const login=await fetch(`${origin}/?token=${token}`,{redirect:'manual',signal});
  assert.equal(login.status,303);
  const cookie = login.headers.getSetCookie().map(v=>v.split(';')[0]).join('; ');
  return async (method,args) => {
    const res=await fetch(`${origin}/api/${method}`,{method:'POST',headers:{cookie,'content-type':'application/json'},
      body:JSON.stringify({type:'client-request',rpcId:`session-test-${++seq}`,method,payload:{args}}), signal});
    assert.equal(res.status,200);
    return (await res.json()).result;
  };
}
try {
  let rpc=await launch();
  const first=await rpc('session/create',{request:{cwd:root}});
  assert.ok(first.ok,JSON.stringify(first.error));
  const id=first.value.sessionId;
  assert.ok(id);
  await stop();
  rpc=await launch();
  // An empty continuation in a pristine session resolves/resumes the agent,
  // then cleanly rejects without needing a model, API credentials, or a tool.
  const result=await rpc('session/prompt',{request:{sessionId:id,mode:'queue',requestId:'no-inference',content:[]}});
  assert.equal(result.error?.code,'session/agent-busy',JSON.stringify(result));
  assert.equal(result.error?.details?.reason,'NO_CONTINUABLE_FAILURE_OR_PENDING_INPUT');
  console.log('Real RC4 web gateway created and cold-resumed the exact session; no generation.');
} catch (error) { console.error(captured.replaceAll(/token=[\w-]+/g,'token=[redacted]').slice(-4000)); throw error; }
finally {await stop();await rm(root,{recursive:true,force:true});}
