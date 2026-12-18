import assert from 'node:assert/strict';
import { mkdtempSync, readFileSync, rmSync, symlinkSync, existsSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { test } from 'node:test';
import { publishWebPid } from '../direct/proot-pid.mjs';

test('only web owns the PRoot pid file and an existing owner or link is never overwritten', t => {
  const root = mkdtempSync(join(tmpdir(), 'pocket-proot-'));
  t.after(() => rmSync(root, {recursive: true, force: true}));
  const pid = join(root, 'web.pid');
  const bin = '/opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js';
  const argv = ['node', bin, 'web'];
  publishWebPid(['node', bin, 'other'], pid, 41);
  publishWebPid(['node', 'worker', 'web'], pid, 42);
  assert.equal(existsSync(pid), false);
  publishWebPid(argv, pid, 43);
  assert.throws(() => publishWebPid(argv, pid, 44), {code: 'EEXIST'});
  const link = join(root, 'other.pid');
  symlinkSync(pid, link);
  assert.throws(() => publishWebPid(argv, link, 45), {code: 'EEXIST'});
  assert.equal(readFileSync(pid, 'utf8'), '43\n');
});
