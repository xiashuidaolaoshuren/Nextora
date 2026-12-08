import { fieldErrorMessageId, type ProblemBody } from '../../api/problem'
import type { MessageId } from '../../i18n/messages'

// A rejected save reports its first field code when it has one. Anything else (network, server, no code) is the generic message.
export function saveFailureMessageId(failure: unknown): MessageId {
  const problem = failure as ProblemBody | undefined
  return fieldErrorMessageId(problem?.errors?.[0]?.code)
}
