import test from 'node:test'
import assert from 'node:assert/strict'
import {inspectWindow,changeWindow} from '../../app/assets/engine/auth/personal-context.mjs'

const m='gpt-6.2-astra'
function fixture(provider,size,extras={}) {
  const services={llm:{async resolveModelInfo(p,id){assert.equal(p,provider);assert.equal(id,m);return {provider:p,id,context:{contextWindow:size()},inputModalities:['text','image']}}},...extras}
  return {get:key=>services[key]}
}
test('unadapted providers show only their declared route and window; no writes',async()=>{
  const ctx=fixture('other',()=>93456);const {view}=await inspectWindow(ctx,'other',m)
  assert.deepEqual(view,{provider:'other',model:m,tokens:93456,image:true});await assert.rejects(changeWindow(ctx,'other',m,'0','standard'))
})
test('Kiro caps choices at native size and uses only the scoped context field',async()=>{
  let tier='',changes=0;const ctx=fixture('kiro-native',()=>tier==='standard'?256000:600000,{kiroProvider:{async invoke(request){
    if(request.op==='modelContext'){assert.deepEqual(Object.keys(request).sort(),['contextTier','id','op']);tier=request.contextTier;changes++}
    return {ok:true,value:{models:[{id:m,contextWindow:600000,enabled:true}],modelDefaults:[{id:m,contextTier:tier,effort:'high'}]}}
  }}});const first=(await inspectWindow(ctx,'kiro-native',m)).view;assert.deepEqual(first.choices.map(c=>c.id),['default','standard','extended']);
  assert.equal((await changeWindow(ctx,'kiro-native',m,first.revision,'standard')).tokens,256000);await assert.rejects(changeWindow(ctx,'kiro-native',m,first.revision,'extended'));assert.equal(changes,1)
})
test('Devin retains every unrelated model parameter and checks account revision',async()=>{
  let rev='revA',saved={maxTokens:64000,temperature:0.3,enabled:true},writes=0;
  const ctx=fixture('devin',()=>saved.contextWindow??1048576,{devinProvider:{async invoke(req){if(req.op==='saveModelSettings'){
    assert.equal(req.accountId,'dummy-account');assert.equal(req.revision,rev);saved=req.settings;rev='revB';writes++
  }return {route:'devin',enabled:true,activeAccountId:'dummy-account',revision:rev,catalogs:[{accountId:'dummy-account',models:[{id:m,enabled:true,settings:saved,defaults:{contextWindow:1048576},effective:{contextWindow:saved.contextWindow??1048576,maxTokens:saved.maxTokens}}]}]}}}})
  const first=(await inspectWindow(ctx,'devin',m)).view;assert.doesNotMatch(JSON.stringify(first),/dummy-account|temperature/);
  assert.equal((await changeWindow(ctx,'devin',m,first.revision,'262144')).tokens,262144);assert.deepEqual(saved,{maxTokens:64000,temperature:0.3,enabled:true,contextWindow:262144});await assert.rejects(changeWindow(ctx,'devin',m,first.revision,'131072'));assert.equal(writes,1)
})
test('kxyAI mixed routes change both exact keys by CAS; no change to unrelated routes or provider switches',async()=>{
  let revision=2;const map={untouched:'standard'};const size=()=>map[m]==='extended'?500000:272000;const ctx=fixture('kxyai',size,{kxyai:{async invoke(req){assert.equal(req.op,'usageRoute');return {modelId:m,contextWindow:size(),contextDefaults:{[m]:272000,['codex/'+m]:272000},enableGateway:true,mixedMode:true}}},settings:{writable:true,
    describe(opts){assert.equal(opts.redactSecrets,true);return [{ns:'dsh-kxyai-provider',revision,value:{enableGateway:true,mixedMode:true,modelContextTiers:map}}]},
    async mutate(ns,ops,expected){assert.equal(ns,'dsh-kxyai-provider');assert.equal(expected,revision++);assert.deepEqual(ops.map(x=>x.path),[['modelContextTiers',m],['modelContextTiers','codex/'+m]]);for(const op of ops)map[op.path[1]]=op.value;}}});
  const first=(await inspectWindow(ctx,'kxyai',m)).view;assert.equal(first.scope,'paired-routes');assert.equal((await changeWindow(ctx,'kxyai',m,first.revision,'extended')).tokens,500000);assert.equal(map.untouched,'standard');await assert.rejects(changeWindow(ctx,'kxyai',m,first.revision,'maximum'))
})
test('separate OpenAI Codex exposes Astra tiers and writes only its own route', async () => {
  const provider = 'kxyai-codex', model = 'gpt-6.3-astra', key = `codex/${model}`
  const saved = { [model]: 'standard' }
  let revision = 1
  const size = () => saved[key] === 'extended' ? 500000 : 272000
  const services = {
    llm: { resolveModelInfo: () => ({ provider, id: model, context: { contextWindow: size() } }) },
    kxyai: { invoke(request) {
      assert.deepEqual(request, { op: 'usageRoute', provider, modelId: model, sessionId: '' })
      return { modelId: model, contextWindow: size(), contextDefaults: { [key]: 272000 }, enableGateway: false }
    } },
    settings: {
      writable: true,
      describe: () => [{ ns: 'dsh-kxyai-provider', revision, value: { modelContextTiers: saved } }],
      mutate(ns, ops, expected) {
        assert.equal(ns, 'dsh-kxyai-provider')
        assert.equal(expected, revision++)
        assert.deepEqual(ops, [{ op: 'set', path: ['modelContextTiers', key], value: 'extended' }])
        saved[key] = 'extended'
      },
    },
  }
  const ctx = { get: name => services[name] }
  const { view } = await inspectWindow(ctx, provider, model)
  assert.deepEqual([...new Set(view.choices.map(c => c.tokens))], [272000, 500000, 872000])
  assert.equal((await changeWindow(ctx, provider, model, view.revision, 'extended')).tokens, 500000)
  await assert.rejects(changeWindow(ctx, provider, model, view.revision, 'maximum'))
  assert.equal(saved[model], 'standard')
})

test('incomplete or contradictory provider reply degrades to read-only, without public account data',async()=>{
  const ctx=fixture('kxyai-codex',()=>128000,{kxyai:{async invoke(){throw Error('private-placeholder')}},settings:{writable:true,describe(){return []}}});const {view,write}=await inspectWindow(ctx,'kxyai-codex',m);assert.equal(view.tokens,128000);assert.equal(write,undefined);assert.doesNotMatch(JSON.stringify(view),/private-placeholder/)
})

test('Kiro restores an explicit equal-cap tier; no false success while that tier remains stored', async () => {
  let tier = 'extended', ignore = true
  const writes = []
  const ctx = fixture('kiro-native', () => 500000, {kiroProvider: {async invoke(req) {
    if (req.op === 'modelContext') { writes.push(req); if (!ignore) tier = req.contextTier }
    return {ok:true, value:{models:[{id:m, contextWindow:500000}], modelDefaults:[{id:m, contextTier:tier}]}}
  }}})
  const first = (await inspectWindow(ctx, 'kiro-native', m)).view
  assert.deepEqual(first.choices.map(c => c.tokens), [500000, 256000])
  assert.notEqual(first.current, 'default')
  await assert.rejects(changeWindow(ctx, 'kiro-native', m, first.revision, 'default'))
  ignore = false
  assert.equal((await changeWindow(ctx, 'kiro-native', m, first.revision, 'default')).current, 'default')
  assert.deepEqual(writes, Array(2).fill({op:'modelContext', id:m, contextTier:''}))
})

test('Devin restores equal-cap and unlisted custom overrides without replacing other model settings', async () => {
  let revision = 0, writes = 0
  const rest = {maxTokens:65536, temperature:0.7}, saved = {...rest}
  const size = () => saved.contextWindow ?? 524288
  const ctx = fixture('devin', size, {devinProvider:{async invoke(req) {
    if (req.op === 'saveModelSettings') {
      assert.equal(req.accountId, 'a'); assert.equal(req.revision, `r${revision}`)
      assert.deepEqual(req.settings, rest); delete saved.contextWindow; revision++; writes++
    }
    return {route:'devin', enabled:true, activeAccountId:'a', revision:`r${revision}`, catalogs:[{accountId:'a',
      models:[{id:m, settings:saved, defaults:{contextWindow:524288}, effective:{contextWindow:size(), maxTokens:saved.maxTokens}}]}]}
  }}})
  for (const n of [524288, 333333]) {
    saved.contextWindow = n
    const first = (await inspectWindow(ctx, 'devin', m)).view
    assert.equal(first.current, String(n))
    const next = await changeWindow(ctx, 'devin', m, first.revision, 'default')
    assert.equal(next.current, 'default'); assert.equal(next.tokens, 524288)
  }
  assert.equal(writes, 2)
})

test('kxy native capacity restores both keys from equal tiers or conflicting mixed routes, without touching others', async () => {
  const keys = [m, 'codex/'+m], sizes = {standard:272000, extended:500000, maximum:872000}
  const tiers = {untouched:'extended'}, cfg = {enableGateway:true, mixedMode:true, modelContextTiers:tiers}
  let revision = 2, writes = 0, ignore = true
  const size = () => Math.min(...keys.map(k => sizes[tiers[k]] ?? 272000))
  const ctx = fixture('kxyai', size, {kxyai:{async invoke() {
    return {modelId:m, contextWindow:size(), contextDefaults:{[keys[0]]:272000,[keys[1]]:272000}, enableGateway:true, mixedMode:true}
  }}, settings:{writable:true, describe(){return [{ns:'dsh-kxyai-provider', revision, value:cfg}]}, async mutate(ns, ops, expected){
    assert.equal(ns, 'dsh-kxyai-provider'); assert.equal(expected, revision)
    assert.deepEqual(ops, keys.map(k => ({op:'set',path:['modelContextTiers',k],value:null})))
    writes++; if (!ignore) { for (const k of keys) delete tiers[k]; revision++ }
  }}})
  for (const [right, current] of [['standard','standard'], ['extended','separate']]) {
    tiers[keys[0]] = 'standard'; tiers[keys[1]] = right
    const first = (await inspectWindow(ctx, 'kxyai', m)).view
    assert.equal(first.current, current); assert.equal(first.tokens, 272000)
    ignore = true; await assert.rejects(changeWindow(ctx, 'kxyai', m, first.revision, 'default'))
    ignore = false; const next = await changeWindow(ctx, 'kxyai', m, first.revision, 'default')
    assert.equal(next.current, 'default'); assert.equal(next.tokens, 272000); assert.deepEqual(tiers, {untouched:'extended'})
    const before = writes; await changeWindow(ctx, 'kxyai', m, next.revision, 'default'); assert.equal(writes, before)
  }
  assert.equal(writes, 4)
})
