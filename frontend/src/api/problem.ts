import type { MessageId } from '../i18n/messages'

export interface FieldErrorBody {
  field?: string
  code?: string
}

export interface ProblemBody {
  code?: string
  title?: string
  detail?: string
  status?: number
  instance?: string
  type?: string
  errors?: FieldErrorBody[]
  // Present on STATUS_STALE: the status and revision the server holds now.
  currentStatus?: string
  statusRevision?: number
}

const PROBLEM_MESSAGE_IDS = {
  NOT_FOUND: 'errors.code.NOT_FOUND',
  JOB_HAS_APPLICATIONS: 'errors.code.JOB_HAS_APPLICATIONS',
  CONFIRMATION_REQUIRED: 'errors.code.CONFIRMATION_REQUIRED',
  INTERACTION_REQUIRED: 'errors.code.INTERACTION_REQUIRED',
  ACTION_ID_CONFLICT: 'errors.code.ACTION_ID_CONFLICT',
  CV_UNSUPPORTED_FORMAT: 'errors.code.CV_UNSUPPORTED_FORMAT',
  CV_TOO_LARGE: 'errors.code.CV_TOO_LARGE',
  CV_STORAGE_UNAVAILABLE: 'errors.code.CV_STORAGE_UNAVAILABLE',
  CV_BUSY: 'errors.code.CV_BUSY',
  CV_UPLOAD_STALE: 'errors.code.CV_UPLOAD_STALE',
  CV_UNAVAILABLE: 'errors.code.CV_UNAVAILABLE',
  INVALID_LABEL: 'errors.code.INVALID_LABEL',
  INVALID_FILENAME: 'errors.code.INVALID_FILENAME',
  INVALID_MULTIPART: 'errors.code.INVALID_MULTIPART',
  VALIDATION_FAILED: 'errors.code.VALIDATION_FAILED',
  CV_TEXT_UNAVAILABLE: 'errors.code.CV_TEXT_UNAVAILABLE',
  MODEL_UNAVAILABLE: 'errors.code.MODEL_UNAVAILABLE',
  ACTION_IN_PROGRESS: 'errors.code.ACTION_IN_PROGRESS',
  EXPORT_BUSY: 'errors.code.EXPORT_BUSY',
  EXPORT_UNAVAILABLE: 'errors.code.EXPORT_UNAVAILABLE',
  WORKSPACE_DELETION_PENDING: 'errors.code.WORKSPACE_DELETION_PENDING',
  WORKSPACE_CHANGED: 'errors.code.WORKSPACE_CHANGED',
} as const satisfies Record<string, MessageId>

const FIELD_ERROR_MESSAGE_IDS = {
  BLANK: 'errors.field.blank',
  INVALID_URL: 'errors.field.invalidUrl',
  UNSUPPORTED_VALUE: 'errors.field.unsupported',
  LESS_THAN_MIN: 'errors.field.lessThanMin',
  INVALID_DATE: 'errors.field.invalidDate',
  DUPLICATE: 'errors.field.duplicate',
  READ_ONLY: 'errors.field.readOnly',
} as const satisfies Record<string, MessageId>

// Field codes the backend sends with a validation failure. Unknown codes fall back to the generic message.
export function fieldErrorMessageId(code: string | undefined): MessageId {
  if (code && Object.hasOwn(FIELD_ERROR_MESSAGE_IDS, code)) {
    return FIELD_ERROR_MESSAGE_IDS[code as keyof typeof FIELD_ERROR_MESSAGE_IDS]
  }
  return 'errors.unknown'
}

export function problemMessageId(problem: ProblemBody | null | undefined): MessageId {
  const code = problem?.code
  if (code && Object.hasOwn(PROBLEM_MESSAGE_IDS, code)) {
    return PROBLEM_MESSAGE_IDS[code as keyof typeof PROBLEM_MESSAGE_IDS]
  }
  return 'errors.unknown'
}
