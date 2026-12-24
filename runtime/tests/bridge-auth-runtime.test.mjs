// Exercise the published WebServer and Connection with provider-owned Peer scopes.
import assert from 'node:assert/strict';
import {request} from 'node:http';
import {createRequire} from 'node:module';
import {cp, mkdtemp, rm, symlink} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import {dirname, join} from 'node:path';
import {pathToFileURL, fileURLToPath} from 'node:url';
import {after, test} from 'node:test';

const prefix = process.env.DSH_PREFIX;
const bridgeEntry = process.env.DSH_BRIDGE_ENTRY
  ?? fileURLToPath(new URL('../bridge/dsh-go-bridge/lib/index.js', import.meta.url));

let runtime, modules;
after(async () => { if (runtime) await rm(runtime, {recursive: true, force: true}); });

async function loadRuntime() {
  runtime = await mkdtemp(join(tmpdir(), 'dsh-bridge-auth-'));
  await cp(dirname(dirname(bridgeEntry)), join(runtime, 'bridge'), {recursive: true});
  await symlink(join(prefix, 'node_modules'), join(runtime, 'node_modules'), 'junction');
  const require = createRequire(join(prefix, 'package.json'));
  const load = name => import(pathToFileURL(require.resolve(name)).href);
  return Promise.all([
    load('@deepseek-ai/cordis'), load('@deepseek-ai/dsh-host-webserver'),
    load('@deepseek-ai/dsh-client-connection'), import(pathToFileURL(join(runtime, 'bridge/lib/index.js')).href),
  ]);
}

async function fixture(t, setup) {
  const [{Context}, {default: WebServer}, Connection, Bridge] = await (modules ??= loadRuntime());
  const ctx = new Context();
  t.after(() => ctx.fiber.dispose());
  await ctx.plugin(WebServer, {host: '127.0.0.1', port: 0});
  const connection = ctx.plugin(Connection);
  await connection;
  const owner = ctx.connection.createPeer({principal: {kind: 'owner'}});
  const viewer = ctx.connection.createPeer({principal: {
    kind: 'share-viewer', shareId: 'fixture-share',
    actor: {providerId: 'fixture', tenantId: 'fixture', subjectId: 'reader'},
  }});
  let checks = 0;
  ctx.connection.authentication.register({
    authenticate(req) {
      checks++;
      const header = req.headers instanceof Headers
        ? req.headers.get('authorization') : req.headers.authorization;
      if (header === 'Bearer fixture-owner') return owner;
      if (header === 'Bearer fixture-viewer') return viewer;
    },
  });
  if (setup) await setup(ctx);
  await ctx.plugin(Bridge, {persist: false});
  ctx.effect(() => ctx.webServer.register({
    kind: 'exact', path: '/fixture/peer',
    handler(_req, res, peer) { res.end(peer.principal.kind); },
  }));
  ctx.effect(() => ctx.webServer.register({
    kind: 'exact', path: '/fixture/public', auth: 'anonymous',
    handler(_req, res) { res.end('public'); },
  }));
  const origin = ctx.webServer.getOrigin();
  return {
    ctx, connection, owner, viewer, checks: () => checks,
    async get(path, token = 'owner', headers = {}, method = 'GET') {
      const response = await fetch(origin + path, {
        method, headers: {...(token ? {authorization: 'Bearer fixture-' + token} : {}), ...headers},
      });
      return {status: response.status, text: await response.text()};
    },
    upgrade(token) {
      return new Promise((resolve, reject) => {
        const req = request(origin + '/dsh-go/v1/stream', {headers: {
          authorization: 'Bearer fixture-' + token,
          connection: 'Upgrade', upgrade: 'websocket',
          'sec-websocket-version': '13', 'sec-websocket-key': 'MDEyMzQ1Njc4OWFiY2RlZg==',
        }});
        req.on('response', res => { res.resume(); res.on('end', () => resolve(res.statusCode)); });
        req.on('upgrade', (res, socket) => { socket.destroy(); resolve(res.statusCode); });
        req.on('error', reject);
        req.setTimeout(3000, () => req.destroy(new Error('upgrade response timed out')));
        req.end();
      });
    },
  };
}

test('native bridge accepts the admitted owner with one credential verification', {skip: !prefix}, async t => {
  const host = await fixture(t), before = host.checks();
  const response = await host.get('/dsh-go/v1/capabilities');
  assert.equal(response.status, 200);
  assert.equal(JSON.parse(response.text).v, 1);
  assert.equal(host.checks() - before, 1);
  assert.equal(await host.upgrade('owner'), 101);
  assert.equal(host.checks() - before, 2);
});

test('native bridge leaves other authenticated and anonymous routes with their declared policy', {skip: !prefix}, async t => {
  const host = await fixture(t);
  assert.deepEqual(await host.get('/fixture/peer', 'viewer'), {status: 200, text: 'share-viewer'});
  const before = host.checks();
  assert.deepEqual(await host.get('/fixture/public', null), {status: 200, text: 'public'});
  assert.equal(host.checks(), before);
});

test('native bridge refuses an authenticated non-owner on HTTP', {skip: !prefix}, async t => {
  const host = await fixture(t);
  assert.equal((await host.get('/dsh-go/v1/capabilities', 'viewer')).status, 403);
});

test('native bridge refuses an authenticated non-owner before stream upgrade', {skip: !prefix}, async t => {
  const host = await fixture(t);
  assert.equal(await host.upgrade('viewer'), 403);
});

test('native bridge retains source, credential and revoked Peer checks', {skip: !prefix}, async t => {
  const host = await fixture(t);
  assert.equal((await host.get('/dsh-go/v1/capabilities', null)).status, 401);
  assert.equal((await host.get('/dsh-go/v1/capabilities', 'owner',
    {origin: 'http://untrusted.example'})).status, 403);
  await host.owner.dispose();
  assert.equal((await host.get('/dsh-go/v1/capabilities')).status, 401);
});
