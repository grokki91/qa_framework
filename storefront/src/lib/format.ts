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

const orderStatuses: Record<string, string> = {
  NEW: 'Ждёт оплаты', PAID: 'Оплачен', ASSEMBLING: 'Собирается', SHIPPED: 'В пути', DELIVERED: 'Доставлен', CANCELLED: 'Отменён',
}

const deliveryStatuses: Record<string, string> = {
  AWAITING_PAYMENT: 'Ждёт оплаты заказа', PREPARING: 'Готовится к отправке', IN_TRANSIT: 'Едет к вам', DELIVERED: 'Доставлена', CANCELLED: 'Отменена',
}

/** Незнакомый статус показывается как есть. */
export const orderStatus = (code: string) => orderStatuses[code] ?? code
export const deliveryStatus = (code: string) => deliveryStatuses[code] ?? code

const forms = new Intl.PluralRules('ru')

/** plural(3, 'товар', 'товара', 'товаров') → «3 товара» */
export function plural(n: number, one: string, few: string, many: string): string {
  const form = forms.select(n)
  return `${n} ${form === 'one' ? one : form === 'few' ? few : many}`
}
