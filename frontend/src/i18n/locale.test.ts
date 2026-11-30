import { describe, expect, it } from 'vitest'
import { formattingLocale, resolveLocale } from './locale'
import { messagesFor } from './messages'
import en from './catalogs/en.json'

describe('resolveLocale', () => {
  it('prefers a stored supported locale', () => {
    expect(resolveLocale({ stored: 'en-XA', navigatorLanguages: ['de-DE'] })).toBe('en-XA')
  })

  it('ignores a stored locale that is not supported', () => {
    expect(resolveLocale({ stored: 'de', navigatorLanguages: [] })).toBe('en')
  })

  it('matches a browser language by its base language', () => {
    expect(resolveLocale({ stored: null, navigatorLanguages: ['en-GB', 'zh-HK'] })).toBe('en')
  })

  it('falls back to English for unsupported browser languages', () => {
    expect(resolveLocale({ stored: null, navigatorLanguages: ['zh-HK'] })).toBe('en')
  })

  it('defaults to English with no stored choice and no languages', () => {
    expect(resolveLocale({ stored: null, navigatorLanguages: [] })).toBe('en')
  })
})

describe('formattingLocale', () => {
  it('formats English with the Hong Kong default region', () => {
    expect(formattingLocale('en')).toBe('en-HK')
  })

  it('keeps an explicit locale such as the pseudo locale', () => {
    expect(formattingLocale('en-XA')).toBe('en-XA')
  })
})

describe('messagesFor', () => {
  it('uses the requested catalog and keeps English for ids it lacks', () => {
    const messages = messagesFor(
      'de',
      { de: { 'shell.brand': 'Nextora DE' } },
      en as Record<string, string>,
    )
    expect(messages['shell.brand']).toBe('Nextora DE')
    expect(messages['errors.unknown']).toBe('Something went wrong. Try again.')
  })

  it('returns the English catalog for a locale with no catalog', () => {
    const messages = messagesFor('xx', {}, en as Record<string, string>)
    expect(messages['shell.brand']).toBe('Nextora')
  })
})
