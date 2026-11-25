import type { MessageId } from '../i18n/messages'

export interface ProblemBody {
  code?: string
  title?: string
  detail?: string
  status?: number
  instance?: string
  type?: string
}

const PROBLEM_MESSAGE_IDS = {
  NOT_FOUND: 'errors.code.NOT_FOUND',
} as const satisfies Record<string, MessageId>

export function problemMessageId(problem: ProblemBody | null | undefined): MessageId {
  const code = problem?.code
  if (code && Object.hasOwn(PROBLEM_MESSAGE_IDS, code)) {
    return PROBLEM_MESSAGE_IDS[code as keyof typeof PROBLEM_MESSAGE_IDS]
  }
  return 'errors.unknown'
}
