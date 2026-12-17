import { useState } from 'react'
import { useT } from '../../i18n/useT'
import { useWorkspace } from '../workspace/useWorkspace'
import { SuggestEvidenceDialog } from './SuggestEvidenceDialog'

// The explicit model action for one CV. Showing it or opening it sends nothing; only the dialog's confirm does.
export function SuggestEvidenceButton({ cvVersionId }: { cvVersionId: string }) {
  const t = useT()
  const workspace = useWorkspace()
  const [open, setOpen] = useState(false)
  const vm = workspace.data
  const ready = vm?.model.kind === 'ready'
  // The label names the provider the workspace reports. Without one (still loading, off, or not reported) it stays generic.
  const provider = vm?.model.kind === 'ready' ? vm.model.provider : undefined

  return (
    <>
      <button type="button" className="btn btn-sm" disabled={!ready} data-cv-version-id={cvVersionId} onClick={() => setOpen(true)}>
        {provider ? t('cvs.suggest.open', { provider }) : t('cvs.suggest.openGeneric')}
      </button>
      {vm && !ready ? <p className="muted small">{t('cvs.suggest.off')}</p> : null}
      {open && vm && ready ? (
        <SuggestEvidenceDialog
          cvVersionId={cvVersionId}
          provider={vm.model.kind === 'ready' ? (vm.model.provider ?? '') : ''}
          model={vm.modelName ?? ''}
          disclosureVersion={vm.disclosureVersion}
          onClose={() => setOpen(false)}
        />
      ) : null}
    </>
  )
}
