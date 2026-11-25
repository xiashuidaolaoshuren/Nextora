export const SUPPORTED_LOCALES = ['en', 'en-XA'] as const
export type Locale = (typeof SUPPORTED_LOCALES)[number]

export const DEFAULT_LOCALE: Locale = 'en'
export const DEFAULT_REGION = 'HK'
export const LOCALE_STORAGE_KEY = 'nextora.locale'

export interface LocaleChoice {
  stored?: string | null
  navigatorLanguages?: readonly string[]
  supported?: readonly string[]
}

export function formattingLocale(locale: string): string {
  return locale === DEFAULT_LOCALE ? `${DEFAULT_LOCALE}-${DEFAULT_REGION}` : locale
}

export function resolveLocale({
  stored,
  navigatorLanguages = [],
  supported = SUPPORTED_LOCALES,
}: LocaleChoice): string {
  if (stored && supported.includes(stored)) {
    return stored
  }
  for (const language of navigatorLanguages) {
    const base = language.split('-')[0].toLowerCase()
    const match = supported.find((candidate) => candidate.split('-')[0].toLowerCase() === base)
    if (match) {
      return match
    }
  }
  return supported[0] ?? DEFAULT_LOCALE
}
