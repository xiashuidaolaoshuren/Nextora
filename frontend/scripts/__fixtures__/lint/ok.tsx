export function Ok({ t }: { t: (id: string) => string }) {
  return (
    <div>
      <h1>{t('page.title')}</h1>
      <input aria-label={t('field.searchLabel')} placeholder={t('field.searchPlaceholder')} />
    </div>
  )
}
