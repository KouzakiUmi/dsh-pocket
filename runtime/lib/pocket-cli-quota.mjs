// Bundled into Pocket's live Claude SDK and Antigravity adapters by patchCliQuota.
// Return only reviewed labels, dimensions and numbers. Never relay errors, tool
// output, transcripts, account identities or billing records to the caller.
function pocketQuotaReset(value) {
  if (typeof value !== 'string' || !/^\d{4}-\d\d-\d\dT\d\d:\d\d:\d\d(?:\.\d+)?(?:Z|[+-]\d\d:\d\d)$/.test(value)) return {};
  const resetsAt = Date.parse(value);
  return Number.isSafeInteger(resetsAt) && resetsAt > 0 ? { resetsAt } : {};
}

export async function pocketClaudeQuota(query, plan, current, timeoutMs = 10000) {
  const unavailable = { kind: 'unavailable' };
  if (!query || !plan || !current()) return unavailable;
  if (plan.channel || ['api-key', 'auth-token', 'cloud'].includes(plan.source) ||
      ['cloud', 'custom-endpoint', 'custom-oauth', 'gateway', 'unix-socket', 'api-key-helper'].includes(plan.route?.kind)) return { kind: 'api' };
  if (plan.route?.kind !== 'first-party' || !['claude-login', 'dsh-auth', 'oauth-env'].includes(plan.source)) return unavailable;
  // Explicitly experimental in @anthropic-ai/claude-agent-sdk 0.3.346.
  const read = query.usage_EXPERIMENTAL_MAY_CHANGE_DO_NOT_RELY_ON_THIS_API_YET;
  if (typeof read !== 'function') return { kind: 'unsupported' };
  let timer;
  try {
    const result = await Promise.race([
      read.call(query, { skipBehaviors: true }),
      new Promise(resolve => { timer = setTimeout(resolve, timeoutMs); }),
    ]);
    if (!current() || result?.rate_limits_available !== true || !result.rate_limits) return unavailable;
    const limits = result.rate_limits;
    const buckets = [];
    const add = (label, pairs) => {
      if (buckets.length >= 8) return;
      const windows = [];
      for (const [name, value] of pairs) {
        // SDK /usage reports percent *used*. The streamed event's unit can differ.
        const used = value?.utilization;
        if (!Number.isFinite(used) || used < 0 || used > 100) continue;
        windows.push({ name, utilization: used / 100, ...pocketQuotaReset(value.resets_at) });
      }
      if (windows.length) buckets.push({ label, windows });
    };
    add('Claude', [['five_hour', limits.five_hour], ['seven_day', limits.seven_day]]);
    add('Claude Opus', [['seven_day', limits.seven_day_opus]]);
    add('Claude Sonnet', [['seven_day', limits.seven_day_sonnet]]);
    add('Claude OAuth', [['seven_day', limits.seven_day_oauth_apps]]);
    if (Array.isArray(limits.model_scoped)) {
      for (const row of limits.model_scoped.slice(0, 8)) add('#' + (buckets.length + 1), [['seven_day', row]]);
    }
    return buckets.length ? { kind: 'ok', buckets } : unavailable;
  } catch (error) {
    if (!current()) return unavailable;
    switch (error?.status ?? error?.statusCode ?? error?.code) {
      case 401: return { kind: 'auth' };
      case 403: return { kind: 'denied' };
      case 429: return { kind: 'limited' };
      case -32601: return { kind: 'unsupported' };
      default: return unavailable;
    }
  } finally {
    clearTimeout(timer);
  }
}

function pocketAgyRows(result) {
  const unavailable = { kind: 'unavailable' };
  if (result?.status !== 'SUCCESS' || result.command?.name !== 'usage' || result.num_turns !== 0) return unavailable;
  const groups = result.command.data?.groups;
  if (!Array.isArray(groups)) return unavailable;
  const buckets = [];
  for (const group of groups.slice(0, 8)) {
    if (!Array.isArray(group?.buckets)) continue;
    const windows = [];
    let label;
    for (const row of group.buckets.slice(0, 16)) {
      if (!row || row.disabled) continue;
      const name = row.window === '5h' ? 'five_hour' : row.window === 'weekly' ? 'seven_day' : undefined;
      if (!name || windows.some(w => w.name === name)) continue;
      const fraction = row.remaining_fraction;
      const amount = row.remaining_amount;
      if (fraction != null && amount != null) continue;
      const remaining = Number.isFinite(fraction) && fraction >= 0 && fraction <= 1 ? { utilization: 1 - fraction }
        : Number.isSafeInteger(amount) && amount >= 0 ? { remainingAmount: amount } : null;
      if (!remaining) continue;
      const known = row.id === 'gemini-5h' || row.id === 'gemini-weekly' ? 'Gemini'
        : row.id === '3p-5h' || row.id === '3p-weekly' ? 'Claude / GPT' : '';
      label = label === undefined || label === known ? known : '';
      windows.push({ name, ...remaining, ...pocketQuotaReset(row.reset_time) });
    }
    if (windows.length) buckets.push({ label: label || '#' + (buckets.length + 1), windows });
  }
  return buckets.length ? { kind: 'ok', buckets } : unavailable;
}

export async function pocketAgyQuota(launch, env, method, current, execFile) {
  const unavailable = { kind: 'unavailable' };
  if (!current() || !env) return unavailable;
  if (method === 'gemini-api-key' || env.GEMINI_API_KEY || env.GOOGLE_GEMINI_BASE_URL) return { kind: 'api' };
  if (method === 'none') return { kind: 'signed-out' };
  // An enterprise login or an explicit opt-out must never fall back to personal OAuth.
  if ((method !== undefined && method !== 'oauth-personal') || /^(1|true)$/i.test(env.AGY_ADC_AUTH ?? '') ||
      !/^(1|true)$/i.test(env.AGY_ACP_ENABLE_OAUTH ?? '')) return { kind: 'unsupported' };
  const { command, args, cwd } = launch;
  if (args?.length !== 1 || args[0] !== 'acp' || typeof command !== 'string' ||
      !/^(?:\/|[a-z]:[\\/]|\\\\)/i.test(command) || !/[\\/]agy(?:\.exe)?$/i.test(command)) return { kind: 'unsupported' };
  const invoke = (argv, timeout) => new Promise(resolve => {
    const child = execFile(command, argv, {
      env, cwd, shell: false, windowsHide: true, timeout, killSignal: 'SIGKILL', maxBuffer: 128 * 1024, encoding: 'utf8',
    }, (error, stdout, stderr) => resolve({ error, stdout, stderr }));
    child?.stdin?.end();
  });
  try {
    // Before 1.5.22 "usage" was not a subcommand. Never offer such a
    // release positional text that might be interpreted as a model prompt.
    const version = await invoke(['--version'], 2500);
    if (!current() || version.error) return unavailable;
    const parts = /\b(\d+)\.(\d+)\.(\d+)\b/.exec(version.stdout + '\n' + version.stderr);
    if (!parts || Number(parts[1]) < 1 || (Number(parts[1]) === 1 &&
        (Number(parts[2]) < 5 || (Number(parts[2]) === 5 && Number(parts[3]) < 22)))) return { kind: 'unsupported' };
    const help = await invoke(['usage', '--help'], 2500);
    if (!current() || help.error) return unavailable;
    const usage = help.stdout + '\n' + help.stderr;
    if (!/^Usage:\s+(?:.*[\\/])?agy(?:\.exe)?\s+usage\s+\[flags\]\s*$/im.test(usage) ||
        !/^\s+--json(?:\s|$)/m.test(usage)) return { kind: 'unsupported' };
    const reply = await invoke(['usage', '--json'], 8500);
    if (!current()) return unavailable;
    if (reply.error) {
      if (reply.error.code === 1 && /Please sign in to view account usage\./.test(reply.stderr)) return { kind: 'signed-out' };
      if (reply.error.code === 2 && /not available with a Gemini API key/.test(reply.stdout)) return { kind: 'api' };
      return unavailable;
    }
    return pocketAgyRows(JSON.parse(reply.stdout));
  } catch {
    return unavailable;
  }
}

export function patchCliQuota(source) {
  if (source.includes('function pocketClaudeQuota(')) throw new Error('Review Pocket CLI quota patch: already applied');
  const once = (marker, replacement) => {
    if (source.split(marker).length !== 2) throw new Error('Review Pocket CLI quota patch: ' + marker);
    source = source.replace(marker, () => replacement);
  };
  const entry = 'function authSourceLabel(plan) {';
  once(entry, [pocketQuotaReset, pocketClaudeQuota, pocketAgyRows, pocketAgyQuota, entry].join('\n'));
  const inventory = 'inventory: () => inventory2.read(),';
  once(inventory, inventory + `
      accountQuota: {
        read() {
          const owner = run, plan = authPlan;
          return pocketClaudeQuota(owner.query, plan, () =>
            !disposing && status !== "disposed" && !auth.reconnecting && !retired.has(owner) &&
            run === owner && authPlan === plan);
        }
      },`);
  const retire = 'retired.add(previous);\n    stopRun(previous);';
  once(retire, retire + '\n    emit([{ type: "account.changed" }]);');

  const method = 'const savedMethod = agy ? selectedAgyAuth(host, launch) : void 0;';
  once(method, method + '\n  let agyQuotaMethod = savedMethod;');
  const switched = 'discovery.connections.set(connection, { init, host, env });';
  once(switched, switched + `
          agyQuotaMethod = id;
          emit([{ type: "account.changed" }]);`);
  once('logout: () => logoutAgy(connection, init, host)', `logout: async () => {
      await logoutAgy(connection, init, host);
      agyQuotaMethod = "none";
      emit([{ type: "account.changed" }]);
    }`);
  const acp = '    // Startup confirms which servers were supplied, not whether they connected.';
  once(acp, `    ...agy && backendId === "acp:agy" ? { accountQuota: {
      read() {
        const owner = connection, method = agyQuotaMethod;
        const binding = discovery.connections?.get(owner);
        const current = () => !!binding && owner === connection && owner.alive && !disposed() &&
          !authentication?.busy && agyQuotaMethod === method && discovery.connections?.get(owner) === binding;
        return pocketAgyQuota(launch, binding?.env && pocketAgentEnvironment(binding.env), method, current, execFile3);
      }
    } } : {},
` + acp);
  return source;
}
