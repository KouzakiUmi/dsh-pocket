import assert from 'node:assert/strict';
import test from 'node:test';
import { createUsage } from '../bridge/dsh-go-bridge/lib/usage.js';

test('ordinary sparse and legacy settlements keep missing, partial and explicit-zero classification', () => {
  const usage = createUsage(); usage.pull(true);
  usage.observe({ type: 'assistant/message', data: { message: { id: 'ordinary' }, stream: [] } });
  usage.observe({ type: 'assistant/attempt', data: { stream: [] } });
  usage.observe({ type: 'assistant/message', data: { usage: { inputTokens: 0, outputTokens: 0 } } });
  usage.observe({ type: 'assistant/message', data: { interrupted: true, usage: { inputTokens: 7, outputTokens: 2 } } });
  usage.observe({ type: 'assistant/message', data: { usage: { reported: { inputTokens: 0, outputTokens: 0 } } } });
  const row = Object.values(usage.pull(true).days)[0];
  assert.equal(row.counts[0], 5);
  assert.deepEqual(row.counts.slice(1, 6), [0, 1, 1, 3, 0]);
  assert.deepEqual(row.counts.slice(6, 11), [0, 1, 1, 3, 0]);
  assert.deepEqual(row.values.slice(0, 2), [0, 0]);
  assert.deepEqual(row.values.slice(8), [7, 2]);
});
