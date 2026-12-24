// Real pinned Agent, preset, prompt, tool and LLM boundaries. Only the model
// transport is synthetic; no network or program execution is needed.
import assert from 'node:assert/strict';
import { mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { join, resolve } from 'node:path';
import { pathToFileURL } from 'node:url';

const suppliedPrefix = process.env.DSH_TEST_PREFIX ?? process.env.DSH_PREFIX;
assert(suppliedPrefix, 'Set DSH_TEST_PREFIX or DSH_PREFIX to the complete patched runtime');
const prefix = resolve(suppliedPrefix);
const base = join(prefix, 'node_modules/@deepseek-ai');
const importModule = name => import(pathToFileURL(join(base, name, 'lib/index.js')));
export const engine = {
  prefix,
  base,
  load: async name => {
    const module = await importModule(name);
    return module.default ?? module;
  },
};
const { Context } = await importModule('cordis');
const { LlmAdapter, createUserMessage } = await importModule('dsh-llm');
const selection = { provider: 'diagnostics-fixture', model: 'deterministic' };

class LocalAdapter extends LlmAdapter {
  requests = [];
  async resolveModel(provider, id) { return { provider, id, name: id }; }
  async *stream(options) {
    this.requests.push({ ...options, sessionId: options.sessionId ?? options.agent?.id ?? options.session?.id });
    yield { type: 'block-start', index: 0, blockType: 'text' };
    yield { type: 'text-delta', index: 0, text: 'Synthetic diagnostics reply.' };
    yield { type: 'block-end', index: 0, block: { type: 'text', text: 'Synthetic diagnostics reply.' } };
    yield { type: 'finish', reason: { kind: 'stop' } };
  }
}

export function requestSystemText(request) {
  return (request?.messages ?? []).filter(message => message.role === 'system'
    || message.source?.kind === 'runtime-context'
    || message.source?.kind === 'instructions'
    || message.source?.form === 'instructions')
    .flatMap(message => typeof message.content === 'string' ? [message.content]
    : Array.isArray(message.content) ? message.content : [])
    .map(part => typeof part === 'string' ? part : part?.text ?? '')
    .join('\n');
}

export async function createFixture({ rootExecutor = 'native' } = {}) {
  const home = await mkdtemp(join(tmpdir(), 'diagnostics-runtime-'));
  const ctx = new Context();
  const previousHome = process.env.DSH_HOME;
  process.env.DSH_HOME = home;
  const mount = async (name, config = {}) => {
    const module = await engine.load(name);
    await ctx.plugin(module.default ?? module, config).await();
  };
  try {
    for (const name of ['dsh-session-data-persisted', 'dsh-session-store', 'dsh-session-projection',
      'dsh-agent', 'dsh-agent-preset-registry', 'dsh-system-prompt', 'dsh-llm', 'dsh-tools',
      rootExecutor === 'ptc' ? 'dsh-tool-registry-ptc' : 'dsh-tool-registry-native', 'dsh-agent-loop']) {
      await mount(name, name === 'dsh-system-prompt'
        ? { includeHarnessIdentity: true, includeRuntimeContext: true } : {});
    }
    const adapter = new LocalAdapter();
    ctx.llm.registerAdapter([selection.provider], adapter);
    await ctx.agentPresets.register({ id: 'ordinary', plugins: [] });
    return {
      engine, home, ctx, requests: adapter.requests,
      async createAgent(sessionId, { preset = 'ordinary' } = {}) {
        const { agent } = await ctx.agents.create({ sessionId, agentOptions: selection,
          meta: { cwd: home, agentPreset: preset },
          setup: async agentCtx => { await ctx.agentPresets.mount(agentCtx, preset); },
        });
        return { agent };
      },
      async send(agent, text) {
        agent.followup(createUserMessage({ source: { kind: 'user' }, content: [{ type: 'text', text }] }));
        await agent.whenIdle();
      },
      async dispose() {
        try { await ctx.fiber.dispose(); }
        finally {
          if (previousHome === undefined) delete process.env.DSH_HOME;
          else process.env.DSH_HOME = previousHome;
          await rm(home, { recursive: true, force: true });
        }
      },
    };
  } catch (error) {
    try { await ctx.fiber.dispose(); }
    finally {
      if (previousHome === undefined) delete process.env.DSH_HOME;
      else process.env.DSH_HOME = previousHome;
      await rm(home, { recursive: true, force: true });
    }
    throw error;
  }
}
