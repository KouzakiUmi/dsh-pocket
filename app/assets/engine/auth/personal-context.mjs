// Private DSH Go compatibility layer. No new plugin interface, no credential or text payloads.
// Plugin snapshots stay on the host. Return only the exact route, window, modalities and safe choices.
const positive = x => Number.isSafeInteger(x) && x > 0 && x <= 0x7fffffff
const valid = s => typeof s === 'string' && s.length > 0 && s.length <= 256 && !/[\x00-\x1f\x7f]/.test(s) && !['__proto__','constructor','prototype'].includes(s)
const plain = x => x !== null && typeof x === 'object' && !Array.isArray(x)
const none = view => ({ view })
const choice = (id, tokens) => ({ id, tokens })
const fail = () => { throw new Error('model window not confirmed') }
const ks = ['standard', 'extended', 'maximum']
const opt = (view, choices, current, scope, state, write) => ({
  view: { ...view, choices, current, scope, revision: String(state) }, write,
})

export async function inspectWindow(ctx, provider, model) {
  if (!valid(provider) || !valid(model)) return fail()
  const llm = ctx.get('llm'); if (!llm) return fail()
  const resolved = await llm.resolveModelInfo(provider, model)
  if (resolved.provider !== provider || resolved.id !== model) return fail()
  const n = resolved.context?.contextWindow, input = resolved.inputModalities
  const view = { provider, model, ...(positive(n) ? { tokens: n } : {}),
    ...(Array.isArray(input) && input.length ? { image: input.includes('image') } : {}) }
  // A missing, changed or mismatched personal provider is never a reason to invent choices.
  try {
    if (provider === 'kiro-native') {
      const api = ctx.get('kiroProvider'); if (!api) return none(view)
      const res = await api.invoke({ op: 'status' }); if (res?.ok !== true) return none(view)
      const data = res.value, row = data.models.find(r => r.id === model && r.enabled !== false)
      const cap = row?.contextWindow; if (!positive(cap) || !Array.isArray(data.modelDefaults)) return none(view)
      const sizes = [256000, 500000, 1000000], choices = [choice('default',cap)]
      for (let i=0;i<ks.length;i++) if (sizes[i] < cap) choices.push(choice(ks[i],sizes[i]))
      const stored = data.modelDefaults.find(r => r.id === model)?.contextTier
      const current = stored == null || stored === '' ? 'default' : stored
      if ((current !== 'default' && !ks.includes(current)) || choices.length < 2) return none(view)
      const effective = choices.find(c => c.id === current)?.tokens ?? cap
      if (effective !== n) return none(view)
      // A stored native/clamped tier has the native count, but is not a cleared override.
      const selected = choices.some(c => c.id === current) ? current : String(effective)
      return opt(view,choices,selected,'model',`${cap}:${stored ?? ''}`,async id => {
        const reply = await api.invoke({op:'modelContext', id:model, contextTier:id === 'default' ? '' : id}); if (reply?.ok !== true) fail()
      })
    }
    if (provider === 'devin') {
      const api = ctx.get('devinProvider'); if (!api) return none(view)
      const data = await api.invoke({op:'read'}), account = data?.activeAccountId
      if (!valid(account) || !valid(data.revision) || data.route !== provider || data.enabled !== true) return none(view)
      const rows = data.catalogs?.find(c => c.accountId === account && !c.error)?.models
      const row = rows?.find(r => r.id === model && r.enabled !== false)
      if (!plain(row?.settings) || !positive(row?.defaults?.contextWindow) || !positive(row?.effective?.contextWindow)) return none(view)
      const cap = row.defaults.contextWindow, current = row.effective.contextWindow, reserve = row.effective.maxTokens
      if (current !== n) return none(view)
      const choices = [choice('default',cap), ...[131072,262144,524288,1048576].filter(x=>x!==cap && x<=cap && (!positive(reserve)||x>=reserve)).map(x=>choice(String(x),x))]
      if (choices.length < 2 || (positive(reserve) && cap < reserve)) return none(view)
      const override = row.settings.contextWindow
      if ((override != null && !positive(override)) || (override ?? cap) !== current) return none(view)
      const selected = override == null ? 'default' : String(override)
      // This provider REPLACES the model settings. Preserve other fields, and pass its required account/revision CAS.
      return opt(view,choices,selected,'account-model',data.revision,async id => {
        const settings = {...row.settings}; if (id === 'default') delete settings.contextWindow; else settings.contextWindow=Number(id)
        await api.invoke({op:'saveModelSettings',accountId:account,modelId:model,revision:data.revision,settings})
      })
    }
    if (provider === 'kxyai' || provider === 'kxyai-codex') {
      const api = ctx.get('kxyai'), settings = ctx.get('settings'); if (!api || !settings?.writable) return none(view)
      const bare = model.replace(/^codex\//,''); if (!valid(bare) || !/^(gpt-6(?:[.-]|$)|deepseek-flash$)/.test(bare)) return none(view)
      const doc = settings.describe({redactSecrets:true}).find(d=>d.ns==='dsh-kxyai-provider')
      const cfg=doc?.value; if (!plain(cfg) || !Number.isSafeInteger(doc.revision)) return none(view)
      const route = await api.invoke({op:'usageRoute',provider,modelId:model,sessionId:''})
      if (route?.modelId !== bare || !plain(route.contextDefaults) || !positive(route.contextWindow) || route.contextWindow !== n) return none(view)
      const key = provider === 'kxyai-codex' ? `codex/${bare}` : model
      if (!Object.hasOwn(route.contextDefaults,key) || (provider === 'kxyai' && !route.enableGateway)) return none(view)
      if (provider === 'kxyai' && cfg.enableGateway && cfg.mixedMode && !route.mixedMode) return none(view)
      const keys=Object.keys(route.contextDefaults); if (!keys.length || keys.some(k=>![bare,`codex/${bare}`].includes(k) || !positive(route.contextDefaults[k])) || (keys.length>1 && !route.mixedMode)) return none(view)
      const sizes = /^deepseek/.test(bare) ? [256000,512000,1000000] : [272000,500000,872000]
      const saved=keys.map(k=>cfg.modelContextTiers?.[k] ?? 'default'); if (saved.some(x=>x!=='default' && !ks.includes(x))) return none(view)
      const selected=saved.every(x=>x===saved[0])?saved[0]:'separate'
      const choices=[choice('default',Math.min(...keys.map(k=>route.contextDefaults[k]))),...ks.map((k,i)=>choice(k,sizes[i]))]
      return opt(view,choices,selected,keys.length>1?'paired-routes':'model',`${doc.revision}:${keys.join('|')}`,async id=>{
        // Patch only our model keys together. Never replace the map that holds unrelated routes.
        await settings.mutate('dsh-kxyai-provider',keys.map(k=>({op:'set',path:['modelContextTiers',k],value:id==='default'?null:id})),doc.revision)
      })
    }
  } catch { /* Never leak provider configuration, account details or provider error messages. */ }
  return none(view)
}

export async function changeWindow(ctx, provider, model, revision, id) {
  if (!valid(id) || typeof revision!=='string' || revision.length>700) return fail()
  const before=await inspectWindow(ctx,provider,model)
  const accepted=before.view.choices?.some(c=>c.id===id)
  if (!before.write || !accepted || before.view.revision!==revision) return fail()
  if (before.view.current!==id) await before.write(id)
  const after=await inspectWindow(ctx,provider,model)
  if (after.view.current!==id || !after.view.choices?.some(c=>c.id===id && c.tokens===after.view.tokens)) return fail()
  return after.view
}
