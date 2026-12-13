import { useId } from 'react'
import { useT } from '../../i18n/useT'
import { ErrorNotice } from '../../ui/ErrorNotice'
import type { ProblemBody } from '../../api/problem'
import { useUploadCv } from './cvMutations'
import { UploadIcon } from '../../ui/icons'

// The client throws the parsed Problem body; anything else has no code.
function problemOf(error: unknown): ProblemBody | null {
  return typeof error === 'object' && error !== null ? (error as ProblemBody) : null
}

// The file is uploaded as chosen. Uploading makes no provider call.
export function CvUpload() {
  const t = useT()
  const inputId = useId()
  const upload = useUploadCv()

  return (
    <section className="upload" aria-labelledby={`${inputId}-title`}>
      <div className="od-fill">
        <h2 id={`${inputId}-title`}>{t('cvs.upload.heading')}</h2>
        <p className="muted small">{t('cvs.upload.help')}</p>
        {upload.isError ? <ErrorNotice problem={problemOf(upload.error)} /> : null}
      </div>
      <label className="btn btn-primary" htmlFor={inputId}>
        <UploadIcon />
        {t('cvs.upload.choose')}
      </label>
      <input
        id={inputId}
        type="file"
        className="sr-only"
        accept=".pdf,.doc,.docx"
        onChange={(event) => {
          const file = event.target.files?.[0]
          event.target.value = ''
          if (file) {
            upload.mutate(file)
          }
        }}
      />
    </section>
  )
}
