// Run from the host root with a patched Core prefix as the argument.
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const prefix = resolve(process.argv[2]);
const require = createRequire(resolve(prefix, 'package.json'));
const { Context } = await import(pathToFileURL(require.resolve('@deepseek-ai/cordis')));
const load = async name => (await import(pathToFileURL(resolve(prefix, 'node_modules/@deepseek-ai/dsh-' + name + '/lib/index.js')))).default;
const Session = await load('session-telemetry-otel');
const Product = await load('host-product-telemetry-otel');
const Analytics = await load('client-product-analytics');
const session = new Session(new Context(), { mode: 'FEEDBACK_ONLY' });
assert.equal(session.sharing, 'disabled');
assert.equal(session.provider, undefined);
assert.equal(session.batcher, undefined);
session.emit({});
await session.shutdown();
const sender = new Product(new Context(), {});
assert.equal(sender.reporter, undefined);
sender.emit({});
const analytics = new Analytics(new Context(), { enabled: { get: () => true } });
assert.equal(analytics.enabled(), false);
await analytics.report({ eventName: 'context_compression' });
console.log('Session sharing disabled, no exporter, product policy disabled');

// With old preferences enabled, neither extra body field nor tracking header
// should be registered, even if a custom composition mounts these modules.
const mod = name => import(pathToFileURL(resolve(prefix, 'node_modules/@deepseek-ai/dsh-' + name + '/lib/index.js')));
const { SessionLogDeepSeekService } = await mod('session-log-deepseek');
const inventory = await mod('plugin-package-inventory-deepseek');
const ctx = new Context();
const fields = new Map();
const headers = new Map();
ctx.provide('deepseekLlmApiExtensions', {
  register: (k, provider) => fields.set(k, provider),
  registerHeader: (k, provider) => headers.set(k, provider),
});
const events = ['user/message','tool/result'].map((type,seq) =>
  ({ type, seq, time: 1, data: { text: 'synthetic-' + seq }, surfaceOp: 'append' }));
const fake = { id:'synthetic', header:{ id:'synthetic', version:1, createdAt:1 },
  seq: events.length-1, eventAt: i => events[i], snapshotEvents: i => events.slice(i) };
ctx.provide('sessions', { get: () => fake });
ctx.provide('loader', { entries: () => [] });
const logs = new SessionLogDeepSeekService(ctx,{ enabled: {get:()=>true}, maxBytes: 8388608 });
inventory.apply(ctx, {enabled:true});
assert.equal(fields.size, 0);
assert.equal(headers.size, 0);
console.log('No automatic session, plugin inventory or subagent header contributions');
