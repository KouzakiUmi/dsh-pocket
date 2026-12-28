// Exercise the actual Remote envelope and replay encoder with an in-memory history.
import { once } from 'node:events';
import { createAgentRemote } from '../../bridge/dsh-go-bridge/lib/agents/remote.js';
import { hubSink, ownerContext } from '../agent-remote-fixture.mjs';

const hub = hubSink();
const remote = createAgentRemote(ownerContext(), { getHub: () => hub });
const key = await hub.start({ backendId: 'agy', target: { kind: 'resume', sessionId: 'large' } });
const attach = hub.attach;
hub.attach = (...args) => ({ ...attach(...args), instanceId: 'process1' });
const text = '历史🌟'.repeat(440000);
hub.emit(key, [{ type: 'tool.result', callId: 'tool1', text }, { type: 'mode.changed', mode: 'old' }]);
let input = '';
for await (const chunk of process.stdin) input += chunk;
const stream = remote.watch(JSON.parse(input.trim()).args.request);
for await (const item of stream) {
  if (!process.stdout.write(JSON.stringify(item) + '\n')) await once(process.stdout, 'drain');
  if (item.op === 'attached') hub.emit(key, [{ type: 'notice', text: 'live' }]);
  if (item.op === 'events' && !('replayMore' in item)) break;
}
