import * as nodeModule from 'node:module';
import { dirname, isAbsolute, join } from 'node:path';
import { pathToFileURL } from 'node:url';

const PACKAGE = '@deepseek-ai/dsh-api-terminal-controller';

// Use the JS siblings emitted with the pinned engine's types. Node 26 removed
// transform mode; erasure alone cannot handle TS constructor properties.
async function load(anchor) {
  const require = nodeModule.createRequire(anchor);
  const root = dirname(require.resolve(`${PACKAGE}/package.json`));
  try {
    const [terminal, retention, shells] = await Promise.all(['terminal', 'retention', 'shells'].map(
      name => import(pathToFileURL(join(root, 'lib/types', `${name}.js`)).href),
    ));
    return { BrowserTerminal: terminal.BrowserTerminal, TerminalRetention: retention.TerminalRetention,
      resolveShell: shells.resolveShell, discoverShells: shells.discoverShells };
  } catch (error) {
    if (error.code !== 'ERR_MODULE_NOT_FOUND') throw error;
  }
  // Older source-only installs and the public-source contract fixture.
  const urls = ['terminal.ts', 'retention.ts', 'shells.ts'].map(name => pathToFileURL(require.resolve(`${PACKAGE}/src/${name}`)).href);
  const sources = `${dirname(urls[0])}/`;
  const hooks = nodeModule.registerHooks({
    load(url, context, next) {
      if (!url.startsWith(sources) || !url.endsWith('.ts')) return next(url, context);
      const { source } = next(url, { ...context, format: 'module' });
      const mode = Number(process.versions.node.split('.')[0]) >= 26 ? 'strip' : 'transform';
      return { format: 'module', source: nodeModule.stripTypeScriptTypes(String(source), { mode }), shortCircuit: true };
    },
  });
  try {
    const [{ BrowserTerminal }, { TerminalRetention }, { resolveShell, discoverShells }] = await Promise.all(urls.map(url => import(url)));
    return { BrowserTerminal, TerminalRetention, resolveShell, discoverShells };
  } finally { hooks.deregister(); }
}

/** The terminal helpers of the running engine, or undefined when they cannot be loaded. */
export async function loadTerminalEngine(anchor) {
  if (typeof anchor !== 'string' || !isAbsolute(anchor)) return;
  try {
    const engine = await load(anchor);
    if (Object.values(engine).every(value => typeof value === 'function')) return engine;
  } catch {}
}
