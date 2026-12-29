import assert from 'node:assert/strict'
import { join } from 'node:path'
import { test } from 'node:test'
import { setImmediate as flush } from 'node:timers/promises'
import { pathToFileURL } from 'node:url'

const dir = join(process.env.DSH_PREFIX, 'node_modules/@deepseek-ai/dsh-api-settings-controller/lib')
const { ModelController } = await import(pathToFileURL(join(dir, 'index.js')))
const { TYPERT } = await import(pathToFileURL(join(dir, 'typert.host.js')))
const schema = TYPERT.invocations.find(item => item.method === 'catalog').result.create()
const models = id => [{ id, name: id }]

function host(providers, resolveModelInfo = async () => ({})) {
  const ctx = {
    llm: {
      listProviders: () => Object.keys(providers).map(id => ({ id, name: id })),
      listModels: id => providers[id](),
      listConfigurableProviders: () => [],
      resolveModelInfo,
    },
    agentDefaultModel: {
      currentSelection: () => ({ provider: 'slow', model: 'saved' }),
      remembersLastSelection: () => true,
      saveSelection: () => assert.fail('catalog read changed the default'),
    },
    get: name => ({ settings: { describe: () => [] }, credentials: {} })[name],
  }
  const owner = { ctx }
  return {
    read: async () => schema.parse(await ModelController.prototype.catalog.call(owner)),
    initialize: () => ModelController.prototype.initializeDefaultModel.call(owner),
  }
}

test('catalog returns healthy rows, bounds refresh concurrency and never reuses another read', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const first = Promise.withResolvers()
  const second = Promise.withResolvers()
  let calls = 0
  const client = host({
    slow: () => (++calls === 1 ? first : second).promise,
    fast: () => models('working'),
    denied: () => { throw Error('unavailable') },
  })
  const initial = client.read()
  await flush()
  t.mock.timers.tick(8_000)
  const partial = await initial
  assert.deepEqual(partial.routableProviders, ['fast'])
  assert.deepEqual(partial.failures.map(x => x.id), ['slow', 'denied'])
  assert.equal(partial.default.model, 'saved')

  const retry = client.read()
  await flush()
  assert.equal(calls, 1)
  const other = await host({ slow: () => models('other login') }).read()
  assert.equal(other.groups[0].models[0].id, 'other login')
  first.resolve(models('stale'))
  await flush()
  assert.equal(calls, 2)
  t.mock.timers.tick(12_000)
  second.resolve(models('saved'))
  const refreshed = await retry
  assert.deepEqual(refreshed.routableProviders, ['slow', 'fast'])
  assert.equal(refreshed.groups[0].models[0].id, 'saved')
  assert.deepEqual(partial.routableProviders, ['fast'])
})

test('empty groups do not cut off the only usable provider at the partial deadline', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const slow = Promise.withResolvers()
  const result = host({ empty: () => [], slow: () => slow.promise }).read()
  await flush()
  t.mock.timers.tick(19_000)
  await flush()
  slow.resolve(models('saved'))
  assert.deepEqual((await result).routableProviders, ['slow'])
})

test('blocked model metadata is cancelled inside the settings RPC deadline', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  let aborted = false
  const result = host({ slow: () => models('saved') }, (_provider, _model, signal) =>
    new Promise((_, reject) => signal.addEventListener('abort', () => {
      aborted = true
      reject(signal.reason)
    }))).read()
  await flush()
  t.mock.timers.tick(25_000)
  const catalog = await result
  assert.equal(aborted, true)
  assert.deepEqual(catalog.groups, [])
  assert.deepEqual(catalog.failures.map(x => x.id), ['slow'])
})

test('initializing a saved default after login still waits for its provider', async t => {
  t.mock.timers.enable({ apis: ['setTimeout'] })
  const slow = Promise.withResolvers()
  let done = false
  const hostState = host({ 'deepseek-account': () => models('account'), slow: () => slow.promise })
  const init = hostState.initialize().then(() => { done = true })
  await flush()
  t.mock.timers.tick(35_000)
  await flush()
  assert.equal(done, false)
  slow.resolve(models('saved'))
  await init
  assert.equal(done, true)
})
