import { screen } from '@testing-library/react'
import { describe, expect, it } from 'vitest'
import en from '../i18n/catalogs/en.json'
import { renderWithIntl } from '../test/renderWithIntl'
import { ErrorNotice } from './ErrorNotice'

describe('ErrorNotice', () => {
  it('renders the catalog message for a known code and not the backend text', () => {
    renderWithIntl(
      <ErrorNotice problem={{ code: 'NOT_FOUND', title: 'Backend Title', detail: 'secret detail' }} />,
    )
    expect(screen.getByRole('alert')).toHaveTextContent(en['errors.code.NOT_FOUND'])
    expect(screen.queryByText(/Backend Title/)).toBeNull()
    expect(screen.queryByText(/secret detail/)).toBeNull()
  })

  it('renders the generic message for an unknown code', () => {
    renderWithIntl(<ErrorNotice problem={{ code: 'BRAND_NEW', title: 'Title', status: 500 }} />)
    expect(screen.getByRole('alert')).toHaveTextContent(en['errors.unknown'])
    expect(screen.queryByText(/Title/)).toBeNull()
  })
})
