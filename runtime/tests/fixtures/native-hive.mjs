// Native Hive interop. Use the shipping bridge and a deterministic in-memory member.
// Only the transport is replaced by JSON lines. No network, account or installed CLI.
import { createInterface } from 'node:readline';
import { stage } from './room-stage.mjs';
import { createAgentRemote } from '../../bridge/dsh-go-bridge/lib/agents/remote.js';

const cleanup = [];
const name = process.argv[2] === 'desk' ? 'desk' : 'host';
const host = await stage({ after: fn => cleanup.push(fn) }, ['helper'],
  async () => name === 'desk' ? 'Answered by desktop' : 'Finished review', undefined, name);
const peer = { signal: new AbortController().signal, principal: { kind: 'owner' } };
const remote = createAgentRemote({ invocation: { peer } }, { getHub: () => host });
const watchers = new Map();
const send = response => process.stdout.write(JSON.stringify(response) + '\n');
async function receive({ id, endpoint, payload }) {
  if (endpoint === 'cancel') {
    watchers.get(id)?.abort();
    return;
  }
  const request = payload?.args?.request;
  if (endpoint === 'agentBackends/call' && ['frames', 'room-open', 'room-say', 'room-add'].includes(request?.op)) {
    if (request.op === 'room-open') request.cwd = host.dataRoot;
    send({ id, result: await remote.call(request) });
    return;
  }
  if (endpoint !== 'agentBackends/watch' || !request?.node) throw Error('expected agentBackends/watch payload.args.request.node');
  const controller = new AbortController();
  watchers.set(id, controller);
  try {
    for await (const value of remote.watch(request, controller.signal)) send({ type: 'item', streamId: id, value });
  } finally {
    watchers.delete(id);
  }
}
const reads = createInterface({ input: process.stdin });
for await (const line of reads) {
  const action = JSON.parse(line);
  receive(action).catch(error => send({ id: action.id, error: error.message }));
}
for (const watch of watchers.values()) watch.abort();
await host.settle();
for (const fn of cleanup) await fn();
