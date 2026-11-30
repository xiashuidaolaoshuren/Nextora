import { render } from '@testing-library/react'
import type { ReactElement } from 'react'
import { IntlProvider } from 'react-intl'
import en from '../i18n/catalogs/en.json'
import type { Catalog } from '../i18n/messages'
import { formattingLocale } from '../i18n/locale'

export function renderWithIntl(
  ui: ReactElement,
  { locale = formattingLocale('en'), catalog }: { locale?: string; catalog?: Catalog } = {},
) {
  return render(
    <IntlProvider locale={locale} defaultLocale="en" messages={catalog ?? en}>
      {ui}
    </IntlProvider>,
  )
}
