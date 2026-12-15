import type { components } from '../../api/schema'

export type WorkspaceStatus = components['schemas']['WorkspaceStatus']

export type StorageKind = 'local' | 'unknown'
export type ModelVm = { kind: 'ready'; provider?: string } | { kind: 'off' }

export interface WorkspaceVm {
  storage: StorageKind
  model: ModelVm
  // The model name for disclosure text. Null when the server does not report one.
  modelName: string | null
  disclosureVersion: number
}

export function toWorkspaceVm(status: WorkspaceStatus): WorkspaceVm {
  const model: ModelVm = status.model.available
    ? status.model.provider
      ? { kind: 'ready', provider: status.model.provider }
      : { kind: 'ready' }
    : { kind: 'off' }

  return {
    storage: status.storage === 'local' ? 'local' : 'unknown',
    model,
    modelName: status.model.available && status.model.model ? status.model.model : null,
    disclosureVersion: status.disclosureVersion,
  }
}
