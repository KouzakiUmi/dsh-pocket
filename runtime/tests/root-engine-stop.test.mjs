// User-facing STOP, not restart. No su, KSU, current engine, account, port or live lock.
// DSH_PREFIX=/opt/dsh node --test --test-concurrency=1 runtime/tests/root-engine-stop.test.mjs
import assert from 'node:assert/strict';
import {spawn} from 'node:child_process';
import {randomUUID} from 'node:crypto';
import {once} from 'node:events';
import {createServer} from 'node:net';
import test from 'node:test';
import {join} from 'node:path';
import {readdirSync} from 'node:fs';
import {pathToFileURL} from 'node:url';

const moduleUrl=new URL('../../app/assets/engine/auth/owned-stop.mjs',import.meta.url).href;
const dir=join(process.env.DSH_PREFIX,'node_modules/@deepseek-ai/dsh/lib');
const file=readdirSync(dir).find(s=>/^profile-boot-.*\.js$/.test(s));assert.ok(file);
const target=pathToFileURL(join(dir,file)).href;

// Use the shipped alpha4 shutdown controller. Its only replacement is a short synthetic disposer.
const program=`
 import {registerHooks} from 'node:module'; import {readFileSync} from 'node:fs';
 const url=${JSON.stringify(target)}; registerHooks({load(u,c,n){return u===url?{format:'module',source:readFileSync(new URL(u),'utf8')+'\\nexport {createProcessShutdown as probeShutdown}',shortCircuit:true}:n(u,c)}});
 const {probeShutdown}=await import(url);const {attachOwnedStop}=await import(${JSON.stringify(moduleUrl)});
 let calls=0;const stop=probeShutdown(async()=>{calls++;console.log('DISPOSE='+calls);await new Promise(r=>setTimeout(r,35));});
 process.on('SIGTERM',()=>stop.interrupt(0));process.on('message',msg=>{if(msg==='fixture-end')process.exit(0)});
 attachOwnedStop(process.env.SYNTHETIC_STOP_ADDRESS);console.log('READY');
`;

async function fixture(t){
  const address='dsh-go-stop-'+randomUUID().replaceAll('-','');const server=createServer();const accept=once(server,'connection');server.listen('\0'+address);await once(server,'listening');
  const p=spawn(process.execPath,['--input-type=module','-e',program],{env:{PATH:process.env.PATH,HOME:'/nonexistent-dsh-stop-fixture',SYNTHETIC_STOP_ADDRESS:address},stdio:['ignore','pipe','pipe','ipc']});
  let out='';p.stdout.on('data',b=>{out+=b.toString()});const end=once(p,'exit');let sock;
  t.after(async()=>{sock?.destroy();server.close();if(p.exitCode==null&&p.signalCode==null){p.send('fixture-end');await end}});
  [sock]=await accept;const guard=Date.now()+3000;while(!out.includes('READY')&&Date.now()<guard)await new Promise(r=>setTimeout(r,5));assert.match(out,/READY/);
  return {p,sock,server,end,out:()=>out};
}

test('stop alone exits the exact live worker even when the supervisor input is not forwarded; its neighbour stays alive',{timeout:7000},async t=>{
  const a=await fixture(t),b=await fixture(t);
  // Both synthetic workers are up; there is deliberately no guardian/stdin stop delivery in this scenario.
  assert.equal(a.p.exitCode,null);assert.equal(b.p.exitCode,null);
  const ack=once(a.sock,'data');a.sock.write('st');await new Promise(r=>setTimeout(r,15));assert.equal(a.p.exitCode,null);a.sock.write('op\n');
  assert.equal((await ack)[0].toString(),'ok\n');assert.deepEqual(await a.end,[0,null]);assert.equal((a.out().match(/DISPOSE=1/g)??[]).length,1);
  assert.equal(b.p.exitCode,null);assert.doesNotMatch(b.out(),/DISPOSE/);
});
test('a wrong or oversized frame, no command, or a lost private channel cannot trigger a stop',{timeout:7000},async t=>{
  for(const frame of ['halt\n','stop\nX','']){const a=await fixture(t);if(frame)a.sock.end(frame);else a.sock.destroy();await new Promise(r=>setTimeout(r,25));assert.equal(a.p.exitCode,null);assert.doesNotMatch(a.out(),/DISPOSE/);a.p.send('fixture-end');await a.end;}
});
