const amounts = new Intl.NumberFormat('ru', { minimumFractionDigits: 2, maximumFractionDigits: 10 })

/** Сумма как её прислал сервер. Лишние знаки не округляются: странная сумма должна быть видна. */
export const money = (value: number) => (typeof value === 'number' ? `${amounts.format(value)} ₽` : String(value))

const dates = new Intl.DateTimeFormat('ru', { day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' })

export function date(iso: string): string {
  const parsed = new Date(iso)
  return Number.isNaN(parsed.getTime()) ? String(iso) : dates.format(parsed)
}

const categories: Record<string, string> = {
  electronics: 'Электроника', books: 'Книги', home: 'Дом', sport: 'Спорт', limited: 'Лимитированное',
}

export const categoryName = (code: string) => categories[code] ?? code

const forms = new Intl.PluralRules('ru')

/** plural(3, 'товар', 'товара', 'товаров') → «3 товара» */
export function plural(n: number, one: string, few: string, many: string): string {
  const form = forms.select(n)
  return `${n} ${form === 'one' ? one : form === 'few' ? few : many}`
}
