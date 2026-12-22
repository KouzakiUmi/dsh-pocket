// Drive the same JSON-RPC sequence as pi-acp 0.0.36 without a provider.
import assert from 'node:assert/strict';
import { test } from 'node:test';

const start = 'Context nearing limit, running automatic compaction...';
const cap = 'Internal error: Auto-compaction failed: Summarization failed: generation hit the token cap and the summary is incomplete';
const cli = `
  const scenario = process.argv[1];
  let count = 0, pending;
  const send = body => console.log(JSON.stringify({jsonrpc:'2.0', ...body}));
  const update = text => send({method:'session/update',params:{sessionId:'pi-test',update:{sessionUpdate:'agent_message_chunk',content:{type:'text',text}}}});
  const answer = (id,stopReason='end_turn') => send({id,result:{stopReason}});
  const fail = (id,message) => send({id,error:{code:-32603,message}});
  require('node:readline').createInterface({input:process.stdin}).on('line', line => {
    const {method,params,id}=JSON.parse(line);
    if (method==='initialize') return send({id,result:{protocolVersion:1}});
    if (method==='session/new') return send({id,result:{sessionId:'pi-test'}});
    if (method==='session/cancel') return answer(pending,'cancelled');
    if (method!=='session/prompt' || params.sessionId!=='pi-test') process.exit(3);
    pending=id;
    const text=params.prompt[0].text;
    count++;
    if (count===1 && scenario!=='manual') {
      if (scenario==='answered') update('already finished');
      update(${JSON.stringify(start)});
      if (scenario==='timeout') return;
      if (scenario==='normal') {
        update('Automatic compaction finished; context was summarized to continue the session.');
        update('answer');
        return answer(id);
      }
      return fail(id, scenario==='quota'?'Auto-compaction failed: quota exceeded':${JSON.stringify(cap)});
    }
    if (count===(scenario==='manual'?1:2)) {
      if (!text.startsWith('/compact ') || !text.includes('1000') || text.includes('ORIGINAL')) return fail(id,'wrong compact request');
      if (scenario==='cancel') return;
      if (scenario==='twice') return fail(id, ${JSON.stringify(cap)});
      if (scenario==='missing') return answer(id);
      update('Compaction completed. (custom instructions applied)\\nTokens before: 120000\\n\\nPRIVATE SUMMARY');
      return answer(id);
    }
    if (scenario!=='recover' || count!==3 || text.includes('ORIGINAL') || !text.includes('Continue')) return fail(id,'unexpected replay');
    update('recovered');
    answer(id);
  });
`;

for (const root of ['agent-host', 'bridge/dsh-go-bridge']) {
  const { createAcpBackend } = await import(`../${root}/lib/vendor/agent-backends/agent-backends.mjs`);
  for (const scenario of ['normal','recover','answered','twice','missing','quota','cancel','timeout','manual','other']) {
    test(`${root}: Pi compaction ${scenario}`, { timeout: 6000 }, async t => {
      const key = scenario === 'other' ? 'other' : 'pi';
      const cwd = process.cwd();
      const backend = createAcpBackend({key, label:key, command:process.execPath, args:['-e',cli,scenario]});
      const session = await backend.open({kind:'create', cwd}, {cwd, locale:()=> 'en', debug() {}});
      t.after(() => session.dispose());
      const events = [];
      const ended = Promise.withResolvers();
      if (scenario === 'timeout') t.mock.timers.enable({apis:['setTimeout']});
      session.subscribe(batch => {
        events.push(...batch);
        for (const event of batch) {
          if (event.type==='compaction.start' && scenario==='timeout') t.mock.timers.tick(310000);
          if (event.type==='notice' && scenario==='cancel') void session.cancel('user');
          if (event.type==='turn.end') ended.resolve(event.reason);
        }
      });
      const sent = await session.submit({clientMessageId:'one',text:scenario==='manual'?'/compact':'ORIGINAL'},'turn');
      assert.equal(sent.accepted,true);
      const result = await ended.promise;
      if (scenario==='timeout') t.mock.timers.reset();
      const of = type => events.filter(e=>e.type===type);
      assert.equal(of('turn.end').length,1);
      assert.equal(of('user.message').length,1);
      if (scenario==='other') {
        assert.equal(of('compaction.start').length,0);
        assert.match(result.message,/token cap/);
        return;
      }
      const success = ['normal','recover','answered','manual'].includes(scenario);
      assert.equal(of('compaction.start').length,1);
      assert.deepEqual(of('compaction.end').map(e=>e.ok),[success]);
      assert.equal(result.kind, success?'completed':scenario==='cancel'?'interrupted':'error');
      assert.ok(!JSON.stringify(events).includes(start));
      assert.ok(!JSON.stringify(events).includes('PRIVATE SUMMARY'));
      if (scenario==='recover') assert.match(JSON.stringify(of('assistant.message')), /recovered/);
      if (scenario==='quota') assert.match(result.message, /quota/);
      if (scenario==='twice') assert.match(result.message, /token cap/);
      if (scenario==='timeout') assert.equal(session.status,'disposed');
      else assert.equal(session.status,'idle');
    });
  }
}
