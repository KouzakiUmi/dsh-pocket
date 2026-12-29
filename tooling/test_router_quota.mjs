// test_pocket_plugins.py verifies both package fingerprints before starting Node.
import assert from 'node:assert/strict';
import { join } from 'node:path';
import { Readable } from 'node:stream';
import { test } from 'node:test';
import { setImmediate as flush } from 'node:timers/promises';
import { pathToFileURL } from 'node:url';
import { NativeCore } from '../runtime/bridge/dsh-go-bridge/lib/native/core.js';
import { LIMITS } from '../runtime/bridge/dsh-go-bridge/lib/native/limits.js';
import { createNativeRoutes } from '../runtime/bridge/dsh-go-bridge/lib/native/routes.js';
import { normalizeScope } from '../runtime/bridge/dsh-go-bridge/lib/native/util.js';

const dir = process.argv[2];
const original = await import(pathToFileURL(join(dir, 'lib/quota-original.js')));
const patched = await import(pathToFileURL(join(dir, 'lib/go-quota.js')));
const bailu = { provider: 'unified-router-bailu', model: 'demo-a' };
const teleai = { provider: 'unified-router-teleai', model: 'demo-b' };
const projection = next => ({
  kind: 'sequenced', asOfSeq: 4,
  values: { modelSelection: { next, lastUsed: teleai } },
});

// Use the packaged plugin, manifest discovery, bridge scope and live feed.
// Only the host's in-memory services and the public quota snapshot are fixtures.
function mount(t, read, { plugin = patched, entries = {} } = {}) {
  const entry = { options: { name: join(dir, 'lib/web-host.js') },
    parent: { tree: { ctx: { baseUrl: pathToFileURL(dir + '/').href } } } };
  entry.fiber = { uid: 1, entry, parent: { fiber: null } };
  const sessions = new Map(), calls = [], cleanups = [];
  const services = {
    loader: { entries: () => [entry] }, sessions,
    sessionController: { projections(request, signal) {
      calls.push({ request, signal });
      return read(request.sessionId);
    } },
  };
  let event, actions, routes;
  const scope = {
    fiber: { parent: { fiber: entry.fiber } },
    effect(install) { cleanups.push(install()); },
  };
  const ctx = {
    get: key => services[key],
    on(type, fn) { assert.equal(type, 'session/event'); event = fn; },
    inject(keys, fn) { assert.deepEqual(keys, ['dshGo']); fn(scope); },
  };
  const core = new NativeCore(ctx, LIMITS, 'test');
  scope.dshGo = { panel(id, def) {
    actions = def.actions;
    core.service.panel.call({ ctx: scope }, id, def);
  } };
  plugin.registerGoQuota(ctx, { snapshotFile: 'unused', load: async () => ({ version: 1, entries }) });
  const dispose = () => { routes?.dispose(); for (const cleanup of cleanups.splice(0).reverse()) cleanup?.(); core.dispose(); };
  t.after(dispose);
  function open(sessionId, locale = 'zh-CN') {
    const target = sessionId ? { sessionId } : {};
    const feed = core.feed('dsh-unified-router', 'quota', 'panel', normalizeScope(target), locale);
    assert.ok(feed);
    return {
      feed,
      data: () => feed.pending?.value ?? feed.data,
      tap: (name, value) => actions[name](target, { value }),
      // A successful data update can still carry an unwanted bad-effect notice.
      // Exercise the same invoke result normalization that Android receives.
      async navigate(action, value) {
        routes ??= createNativeRoutes(core);
        const body = { v: 1, pkg: 'dsh-unified-router', id: 'quota', surface: 'panel',
          scope: target, locale, userGesture: true, action, value };
        const req = Readable.from([Buffer.from(JSON.stringify(body))]);
        req.method = 'POST';
        req.headers = { 'content-type': 'application/json' };
        let status, response;
        const res = { writeHead(code) { status = code; }, end(text) { response = JSON.parse(text); } };
        await routes.handle(req, res, '/dsh-go/v1/invoke');
        assert.equal(status, 200);
        assert.deepEqual(response, { v: 1, effects: [], issues: [] });
      },
      close: () => feed.stop(),
    };
  }
  return { open, calls, event, services, dispose };
}

test('read-only follow leaves no live session: reproduce the overview, then follow the exact next route', async t => {
  const read = () => projection(bailu);
  const before = mount(t, read, { plugin: original }).open('cold');
  const { open, calls } = mount(t, read);
  const first = open('cold'), second = open('cold', 'en'), global = open();
  await flush();
  assert.equal(before.data().providerLabel, '全部渠道');
  assert.equal(before.data().actions.some(a => a.action === 'follow'), false);
  assert.equal(global.data().providerLabel, '全部渠道');
  assert.deepEqual(calls.map(c => c.request), [{ sessionId: 'cold' }]);
  assert.ok(calls[0].signal instanceof AbortSignal);
  assert.equal(first.data().providerLabel, '白鹿 OpenAPI');
  assert.match(second.data().caption, /demo-a/);
  first.tap('overview');
  assert.ok(first.data().actions.some(a => a.action === 'follow'));
  second.tap('follow');
  assert.equal(first.data().providerLabel, '白鹿 OpenAPI');
  assert.equal(global.data().providerLabel, '全部渠道');
});

test('a live selection cancels a pending history read and wins against its late result', async t => {
  const cold = Promise.withResolvers();
  const { open, event, calls } = mount(t, () => cold.promise);
  const panel = open('active');
  await flush();
  const chosen = { type: 'model/selection', data: teleai };
  const subject = { id: 'active', snapshotEvents: () => [chosen] };
  event(subject, chosen);
  assert.equal(calls[0].signal.aborted, true);
  cold.resolve(projection(bailu));
  await flush();
  assert.equal(panel.data().providerLabel, '天翼 AI');
  const header = { type: 'request/header', data: { header: { config: bailu } } };
  event({ id: 'active', snapshotEvents: () => [header] }, header);
  assert.equal(panel.data().providerLabel, '白鹿 OpenAPI');
});

test('mounted chats use the modelSelection projection without replaying the full transcript', async t => {
  const { services, open, calls } = mount(t, () => null);
  const queries = [];
  services.sessions.set('live', { id: 'live', snapshotEvents: () => [{ type: 'model/selection', data: teleai }] });
  services.sessionProjections = { getProjections(subject, keys) {
    queries.push([subject.id, keys]);
    return projection(bailu);
  } };
  const panel = open('live');
  await flush();
  assert.deepEqual(queries, [['live', ['modelSelection']]]);
  assert.equal(panel.data().providerLabel, '白鹿 OpenAPI');
  assert.equal(calls.length, 0);
});

test('detaching and reattaching during linger catches up, respects manual navigation and expires it on disposal', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] });
  const tick = () => t.mock.timers.tick(Math.ceil(1000 / LIMITS.dataHz));
  const { open, services, event, calls } = mount(t, () => projection(bailu));
  const session = { id: 'same' };
  function subscribe(id, rev) {
    const { feed, tap } = open(session.id);
    const messages = [], sub = { id, send: frame => messages.push(frame) };
    feed.attach(sub, rev);
    return { feed, tap, messages, detach: () => feed.detach(sub) };
  }
  const first = subscribe('first');
  await flush();
  tick();
  assert.match(first.feed.data.caption, /demo-a/);
  services.sessions.set(session.id, session);
  function select(next) {
    services.sessionProjections = { getProjections: () => projection(next) };
    event(session, { type: 'model/selection', data: next });
    tick();
  }
  select(teleai);
  const last = first.messages.at(-1);
  assert.equal(last.t, 'patch');
  assert.match(last.merge.caption, /demo-b/);
  first.detach();
  select(bailu);
  assert.equal(first.messages.at(-1), last);
  const resumed = subscribe('resumed', last.rev);
  assert.equal(resumed.feed, first.feed);
  assert.match(resumed.messages[0].data.caption, /demo-a/);

  resumed.tap('overview');
  tick();
  resumed.detach();
  select(teleai);
  const browsing = subscribe('browsing');
  assert.equal(browsing.feed, resumed.feed);
  assert.equal(browsing.messages[0].data.providerLabel, '全部渠道');
  assert.equal(browsing.messages[0].data.actions.find(a => a.action === 'follow')?.label, '跟随当前模型');
  browsing.tap('follow');
  tick();
  assert.match(browsing.feed.data.caption, /demo-b/);
  browsing.tap('overview');
  tick();
  browsing.detach();
  t.mock.timers.tick(LIMITS.feedLingerMs);
  const fresh = subscribe('fresh');
  await flush();
  tick();
  assert.notEqual(fresh.feed, browsing.feed);
  assert.match(fresh.feed.data.caption, /demo-b/);
  assert.equal(calls.length, 1, 'only the cold chat needs a history read');
});

test('a manually opened channel stays pinned through model changes until follow is tapped', async t => {
  const entries = { 'bailu/apikey.snapshot': { value: { hasApiKey: true } } };
  const { open, event } = mount(t, () => projection(teleai), { entries });
  const panel = open('browsing');
  await flush();
  await panel.navigate('overview');
  const list = panel.data().body.find(node => node.type === 'list');
  const action = list?.items.find(row => row.action?.args?.provider === 'bailu')?.action;
  assert.equal(action?.id, 'channel');
  await panel.navigate(action.id, action.args);
  for (const data of [bailu, teleai]) {
    const chosen = { type: 'model/selection', data };
    event({ id: 'browsing', snapshotEvents: () => [chosen] }, chosen);
    assert.equal(panel.data().providerLabel, '白鹿 OpenAPI');
    assert.doesNotMatch(panel.data().caption, /demo-/);
    assert.ok(panel.data().actions.some(a => a.action === 'follow'));
  }
  await panel.navigate('follow');
  assert.match(panel.data().caption, /demo-b/);
});

test('overview survives unavailable, disabled, external and migration-only hints, refresh retries', async t => {
  const results = new Map([
    ['hint', { ...projection(teleai), kind: 'migration-required' }],
    ['external', projection({ provider: 'teleai', model: 'demo-b' })],
    ['disabled', projection(bailu)],
    ['empty', projection(null)],
  ]);
  const { open } = mount(t, id => {
    if (!results.has(id)) throw new Error('session unavailable');
    return results.get(id);
  }, { entries: { 'bailu/apikey.snapshot': { value: { registerProvider: false } } } });
  const panels = [...results.keys()].map(id => open(id));
  const retry = open('retry');
  await flush();
  for (const panel of [...panels, retry]) assert.equal(panel.data().providerLabel, '全部渠道');
  results.set('retry', projection(teleai));
  retry.tap('refresh');
  await flush();
  assert.equal(retry.data().providerLabel, '天翼 AI');
  for (const panel of panels) assert.equal(panel.data().providerLabel, '全部渠道');
});

test('only the last subscriber cancels a read and a reopened panel rejects stale data', async t => {
  const pending = Promise.withResolvers();
  let count = 0;
  const { open, calls, dispose } = mount(t, () => ++count === 2 ? projection(teleai) : pending.promise);
  const a = open('same'), b = open('same', 'en');
  await flush();
  a.close();
  assert.equal(calls[0].signal.aborted, false);
  b.close();
  assert.equal(calls[0].signal.aborted, true);
  const fresh = open('same');
  await flush();
  pending.resolve(projection(bailu));
  await flush();
  assert.equal(fresh.data().providerLabel, '天翼 AI');
  open('busy');
  dispose();
  assert.equal(calls.at(-1).signal.aborted, true);
});
