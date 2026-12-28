import { ApiError } from './http'

const KEY = 'storefront.checkout'

/**
 * Ключ идемпотентности: один на одну попытку оформления. Он переживает двойное нажатие, обрыв связи и обновление
 * страницы: пока магазин не дал окончательного ответа, повтор обязан вернуть тот же заказ. После ответа попытка закончена.
 */
export const checkoutKey = {
  get(): string {
    let key = sessionStorage.getItem(KEY)
    if (!key) sessionStorage.setItem(KEY, key = crypto.randomUUID())
    return key
  },

  finish() {
    sessionStorage.removeItem(KEY)
  },

  /** Обрыв связи или сбой сервера ничего не говорят о том, создан ли заказ. Отказ с кодом 4xx — говорит. */
  finishIfRefused(error: unknown) {
    if (error instanceof ApiError && error.status >= 400 && error.status < 500) this.finish()
  },
}
