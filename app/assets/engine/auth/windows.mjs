// The Pocket release mounts only this entry. Keep the established wire names
// without loading the subscription bridge, credential stores or OAuth flows.
import { createRequire } from 'node:module'
import { pathToFileURL } from 'node:url'
import { changeWindow, inspectWindow } from './personal-context.mjs'
import { attachOwnedStop, OWNER_ENV } from './owned-stop.mjs'

if (process.env[OWNER_ENV]) {
  const address = process.env[OWNER_ENV]
  delete process.env[OWNER_ENV]
  attachOwnedStop(address)
}

// A guest overlay lives outside the installation. Use the host's own protocol
// instance so its Remote markers and the gateway agree.
async function hostImport(specifier) {
  const anchors = [process.argv[1], '/opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js']
  const failures = []
  for (const anchor of anchors.filter(Boolean)) {
    try {
      return await import(pathToFileURL(createRequire(anchor).resolve(specifier)).href)
    } catch (error) {
      failures.push(`${anchor}: ${error?.code ?? error?.message ?? error}`)
    }
  }
  try {
    return await import(specifier)
  } catch (error) {
    failures.push(`bare: ${error?.code ?? error?.message ?? error}`)
  }
  throw new Error(`dsh-app: cannot load ${specifier} from the DSH install (${failures.join('; ')})`)
}

const { TypertRemoteService, Remote, RemoteError } = await hostImport('@deepseek-ai/dsh-typert-protocol')
export { Remote, RemoteError }
const initializers = []

export default class ModelWindows extends TypertRemoteService {
  static inject = ['llm']

  constructor(ctx) {
    super(ctx, 'appAuth')
    this.windowOwner = ctx
    for (const mark of initializers) mark.call(this)
  }

  async modelWindow(provider, model) {
    try { return (await inspectWindow(this.windowOwner, provider, model)).view }
    catch { throw new RemoteError('app-model/unavailable', 'Model window unavailable', {}) }
  }

  async selectModelWindow(provider, model, revision, choice) {
    try { return await changeWindow(this.windowOwner, provider, model, revision, choice) }
    catch { throw new RemoteError('app-model/unconfirmed', 'Model window could not be confirmed; read again', {}) }
  }
}

for (const name of ['modelWindow', 'selectModelWindow']) {
  Remote(ModelWindows.prototype[name], {
    kind: 'method', name, static: false, private: false,
    addInitializer: initializer => initializers.push(initializer),
  })
}
