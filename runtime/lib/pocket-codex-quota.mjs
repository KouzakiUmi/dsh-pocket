// Bundled into the Codex session by patchCodexQuota. Never submit a prompt,
// refresh credentials, publish a transcript event or forward an RPC diagnostic.
export async function pocketCodexQuota(hub, auth, current) {
  const unavailable = { kind: 'unavailable' };
  const api = { kind: 'api' };
  if (!auth || !current()) return unavailable;
  if (auth.source === 'channel' || auth.source === 'api-key') return api;
  if (!auth.route?.firstParty) return auth.route?.reason === 'config-unavailable' ? unavailable : api;
  const route = auth.route;
  const generation = hub.generation;
  const valid = () => current() && generation === hub.generation && auth.route === route && !auth.managedFailed;
  try {
    const account = await hub.call(CLIENT.accountRead, { refreshToken: false }, { timeoutMs: 5000 });
    if (!valid()) return unavailable;
    if (account?.account?.type === 'apiKey') return api;
    if (account?.account === null && account.requiresOpenaiAuth === true) return { kind: 'signed-out' };
    if (account?.account?.type !== 'chatgpt' &&
        !(account?.account?.type === 'chatgptAuthTokens' && auth.source === 'dsh-auth')) return unavailable;
    const result = await hub.call(CLIENT.accountRateLimitsRead, {}, { timeoutMs: 10000 });
    if (!valid()) return unavailable;
    // App-server may report several model buckets, or just the legacy snapshot.
    const buckets = [];
    const append = (id, snapshot) => {
      if (!snapshot || buckets.length === 8) return;
      const rows = rateLimitOf({ rateLimits: snapshot }).view?.windows ?? [];
      const windows = rows.filter(w => Number.isFinite(w.utilization) && w.utilization >= 0 && w.utilization <= 1)
        .map(w => ({
          name: w.name, utilization: w.utilization,
          ...Number.isSafeInteger(w.resetsAt) && w.resetsAt > 0 ? { resetsAt: w.resetsAt } : {}
        }));
      const credits = snapshot.credits;
      const balance = credits?.balance;
      const unlimited = credits?.unlimited === true;
      const hasBalance = (typeof balance === 'string' || typeof balance === 'number') &&
        /^\d{1,12}(?:\.\d{1,8})?$/.test(String(balance));
      if (!windows.length && !unlimited && !hasBalance) return;
      // No arbitrary server text, account names, IDs or URLs cross the wire.
      const label = /^(?:codex|codex[_-]spark|gpt-\d+(?:\.\d+)?(?:-codex)?(?:-spark)?)$/i.test(id)
        ? id : '#' + (buckets.length + 1);
      buckets.push({ label, windows, ...unlimited ? { unlimited } : hasBalance ? { balance: String(balance) } : {} });
    };
    for (const [id, snapshot] of Object.entries(result?.rateLimitsByLimitId ?? {})) append(id, snapshot);
    if (!buckets.length) append('codex', result?.rateLimits);
    return buckets.length ? { kind: 'ok', buckets } : unavailable;
  } catch (error) {
    if (!valid()) return unavailable;
    switch (error?.data?.statusCode ?? error?.statusCode ?? error?.code) {
      case 401: return { kind: 'auth' };
      case 403: return { kind: 'denied' };
      case 429: return { kind: 'limited' };
      case -32601: return { kind: 'unsupported' };
      default: return unavailable;
    }
  }
}

export function patchCodexQuota(source) {
  const once = (marker, replacement) => {
    if (source.split(marker).length !== 2) throw new Error('Review Pocket Codex quota patch: ' + marker);
    source = source.replace(marker, () => replacement);
  };
  const parser = 'function rateLimitOf(params) {';
  once(parser, pocketCodexQuota.toString() + '\n' + parser);
  const auth = 'const accountUsage = deps.auth?.source !== "channel";';
  once(auth, auth + '\n  let quotaRevision = 0;');
  const update = 'if (method === NOTIFY.accountRateLimitsUpdated) {';
  once(update, `if (method === NOTIFY.accountUpdated || method === NOTIFY.accountLoginCompleted) {
      quotaRevision++;
      emit([{ type: "account.changed" }]);
    }
    ` + update);
  once('if (!accountUsage) return;', 'if (!accountUsage || !deps.auth?.route?.firstParty || deps.auth.source === "api-key") return;');
  const entry = 'inventory: createCodexInventory({ hub, cwd: opened.cwd, codexHome, threadId: () => threadId }),';
  once(entry, entry + `
      accountQuota: {
        read() {
          const version = quotaRevision;
          return pocketCodexQuota(hub, deps.auth, () => !disposing && !permanentlyLost && version === quotaRevision);
        }
      },`);
  return source;
}
