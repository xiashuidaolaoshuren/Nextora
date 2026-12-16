import { describe, expect, it } from 'vitest'
import { toWorkspaceVm } from './toWorkspaceVm'

describe('toWorkspaceVm', () => {
  it('reports local storage and an unavailable model as off, without a provider', () => {
    const vm = toWorkspaceVm({
      storage: 'local',
      model: { available: false, provider: 'anthropic' },
      disclosureVersion: 1,
    })
    expect(vm.storage).toBe('local')
    expect(vm.model).toEqual({ kind: 'off' })
    expect(vm.disclosureVersion).toBe(1)
  })

  it.each([
    { provider: 'Anthropic', model: 'claude-sonnet-5-5' },
    { provider: 'DeepSeek', model: 'deepseek-v4-pro' },
  ])('reports an available model with its provider and model: $provider', ({ provider, model }) => {
    const vm = toWorkspaceVm({
      storage: 'local',
      model: { available: true, provider, model },
      disclosureVersion: 1,
    })
    expect(vm.model).toEqual({ kind: 'ready', provider })
    expect(vm.modelName).toBe(model)
  })

  it('reports an available model without a provider generically', () => {
    const vm = toWorkspaceVm({
      storage: 'local',
      model: { available: true },
      disclosureVersion: 1,
    })
    expect(vm.model).toEqual({ kind: 'ready' })
  })

  it('does not claim local storage for an unrecognized storage value', () => {
    const vm = toWorkspaceVm({
      storage: 'remote-unknown',
      model: { available: false },
      disclosureVersion: 1,
    })
    expect(vm.storage).toBe('unknown')
  })
})
