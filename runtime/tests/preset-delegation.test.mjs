// A saved preset replaces the complete plugin array, including packages retired in 0.4.
import assert from 'node:assert/strict';
import { createRequire } from 'node:module';
import { resolve } from 'node:path';
import { pathToFileURL } from 'node:url';
import { test } from 'node:test';

const require = createRequire(resolve(process.env.DSH_PREFIX, 'package.json'));
const load = name => import(pathToFileURL(require.resolve('@deepseek-ai/' + name)));
const { Context } = await load('cordis');
const { default: AgentPreset } = await load('dsh-agent-preset');

async function register(t, group) {
  const ctx = new Context();
  t.after(() => ctx.fiber.dispose());
  let registered;
  ctx.provide('agentPresets', { register(config) { registered = config; return () => {}; } });
  await ctx.plugin(AgentPreset, { id: 'saved', plugins: [group] }).await();
  return registered.plugins[0];
}

for (const disabled of [true, false]) {
  test(`saved delegation migrates only exact workflow rows (disabled=${disabled})`, async t => {
    const subagents = [
      { id: 'tool-subagent-control', name: '@deepseek-ai/dsh-tool-subagent-control', config: { interrupt: false } },
      { id: 'tool-subagent', name: '@deepseek-ai/dsh-tool-subagent',
        config: { provider: 'spawn', toolName: 'subagent', modelSelection: true, modelDiscovery: true } },
      { id: 'tool-subagent-fork', name: '@deepseek-ai/dsh-tool-subagent', config: { provider: 'fork', toolName: 'subagent_fork' } },
    ];
    const state = disabled ? { disabled } : {};
    const group = { id: 'delegation', name: 'cordis:group', group: true, isolate: { workflowEngine: true },
      config: [...subagents,
        { id: 'workflow-ptc', name: '@deepseek-ai/dsh-workflow-ptc', config: { provider: 'spawn' }, ...state },
        { id: 'tool-workflow', name: '@deepseek-ai/dsh-tool-workflow', ...state },
      ] };
    const expected = { id: 'delegation', name: 'cordis:group', group: true, config: subagents };
    assert.deepEqual(await register(t, group), expected);
    assert.equal(group.config.length, 5);
    const rc1 = structuredClone(group);
    delete rc1.config[0].config;
    assert.deepEqual(await register(t, rc1), expected);
    group.config[3].config.provider = 'user-defined';
    assert.deepEqual(await register(t, group), group);
  });
}
