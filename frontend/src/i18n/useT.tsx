import { FormattedMessage, useIntl } from 'react-intl'
import type { MessageId } from './messages'

export type MessageValues = Record<string, string | number>

export function useT() {
  const intl = useIntl()
  return (id: MessageId, values?: MessageValues) =>
    intl.formatMessage({ id }, values as Record<string, string> | undefined)
}

export function Msg({ id, values }: { id: MessageId; values?: MessageValues }) {
  return <FormattedMessage id={id} values={values} />
}
