import assert from 'node:assert/strict';
import { once } from 'node:events';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import { test } from 'node:test';
import { createLookup } from '../direct/dns.mjs';
import { createBootCache, PASS } from '../boot/boot-cache.mjs';

test('direct/dns pure-JS option validation matches Node error codes and TTL cache honors refresh and immutability', async (t) => {
  const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'track-e-dns-'));
  t.after(() => fs.rmSync(tmp, { recursive: true, force: true }));
  const resolvConf = path.join(tmp, 'resolv.conf');
  const hostsFile = path.join(tmp, 'hosts');
  fs.writeFileSync(resolvConf, 'nameserver 192.0.2.53\n');
  fs.writeFileSync(hostsFile, '127.0.0.1 localhost\n');

  let calls = 0;
  let answerIp = '192.0.2.10';
  class TtlResolver {
    setServers() {}
    resolve4(host, cb) {
      calls++;
      queueMicrotask(() => {
        if (host === 'err.test') cb(Object.assign(new Error('ENOTFOUND'), { code: 'ENOTFOUND' }));
        else cb(null, [{ address: answerIp, ttl: 30 }]);
      });
    }
    resolve6(_host, cb) {
      calls++;
      queueMicrotask(() => cb(Object.assign(new Error('ENODATA'), { code: 'ENODATA' })));
    }
  }
  const adapter = createLookup({ resolvConf, hostsFile, Resolver: TtlResolver, watch: false, cache: true });
  t.after(() => adapter.close());

  // Option validation parity
  assert.throws(() => adapter.lookup('example.test', { family: 9 }, () => {}), { code: 'ERR_INVALID_ARG_VALUE' });
  assert.throws(() => adapter.lookup('example.test', { all: 1 }, () => {}), { code: 'ERR_INVALID_ARG_TYPE' });
  await assert.rejects(adapter.promiseLookup('example.test', { family: 'IPv4' }), { code: 'ERR_INVALID_ARG_VALUE' });
  await assert.rejects(adapter.promiseLookup('example.test', { order: 'invalid' }), { code: 'ERR_INVALID_ARG_VALUE' });

  // Cache hit, immutability, error non-caching, and refresh flush
  const first = await adapter.promiseLookup('cached.test', { family: 4, all: true });
  assert.deepEqual(first, [{ address: '192.0.2.10', family: 4 }]);
  assert.equal(calls, 1);
  first[0].address = '0.0.0.0';
  const second = await adapter.promiseLookup('cached.test', { family: 4, all: true });
  assert.deepEqual(second, [{ address: '192.0.2.10', family: 4 }]);
  assert.equal(calls, 1, 'cached TTL answer must avoid repeat resolver call');

  await assert.rejects(adapter.promiseLookup('err.test', 4), { code: 'ENOTFOUND' });
  await assert.rejects(adapter.promiseLookup('err.test', 4), { code: 'ENOTFOUND' });
  assert.equal(calls, 3, 'negative replies must not be cached');

  answerIp = '192.0.2.20';
  adapter.refresh();
  const afterRefresh = await adapter.promiseLookup('cached.test', 4);
  assert.deepEqual(afterRefresh, { address: '192.0.2.20', family: 4 });
  assert.equal(calls, 4, 'refresh must flush cached DNS answers');
});

test('boot-cache fast-paths repeated direct and deep ENOENT misses without extra lstat calls', () => {
  let lstats = 0;
  const present = new Set(['/opt', '/opt/dsh', '/opt/dsh/node_modules', '/opt/dsh/node_modules/pkg']);
  const fsImpl = {
    lstatSync(p) {
      lstats++;
      if (present.has(p)) return { isSymbolicLink: () => false };
      throw Object.assign(new Error('ENOENT'), { code: 'ENOENT' });
    },
    realpathSync: Object.assign((p) => p, { native: (p) => p }),
    readFileSync() { throw new Error('unused'); },
  };
  const cache = createBootCache({ roots: ['/opt/dsh/'], fsImpl });
  const directMiss = '/opt/dsh/node_modules/missing';
  const deepMiss = '/opt/dsh/node_modules/pkg/node_modules/a/b/package.json';

  assert.deepEqual(cache.real(directMiss), { code: 'ENOENT', at: directMiss });
  const afterDirect = lstats;
  for (let i = 0; i < 10; i++) {
    assert.deepEqual(cache.real(directMiss), { code: 'ENOENT', at: directMiss });
  }
  assert.equal(lstats, afterDirect);

  assert.deepEqual(cache.real(deepMiss), { code: 'ENOENT', at: '/opt/dsh/node_modules/pkg/node_modules' });
  const afterDeep = lstats;
  for (let i = 0; i < 10; i++) {
    assert.deepEqual(cache.real(deepMiss), { code: 'ENOENT', at: '/opt/dsh/node_modules/pkg/node_modules' });
  }
  assert.equal(lstats, afterDeep);
  assert.equal(cache.real('/outside/file'), PASS);

  // clear() flushes both component and miss-path caches.
  cache.clear();
  present.add(directMiss);
  assert.equal(cache.real(directMiss), directMiss);
});
