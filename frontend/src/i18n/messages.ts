import en from './catalogs/en.json'

export type Catalog = Record<string, string>
export type MessageId = keyof typeof en

export const SOURCE_CATALOG: Catalog = en

export function messagesFor(
  locale: string,
  catalogs: Record<string, Catalog>,
  source: Catalog = SOURCE_CATALOG,
): Catalog {
  if (locale === 'en') {
    return { ...source }
  }
  return { ...source, ...(catalogs[locale] ?? {}) }
}
