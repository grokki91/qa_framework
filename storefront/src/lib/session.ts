/** Токены покупателя. Лежат в localStorage, поэтому вход общий для всех вкладок. */
export interface Tokens {
  accessToken: string
  refreshToken: string
}

const KEY = 'storefront.session'
const listeners = new Set<() => void>()

function read(): Tokens | null {
  try {
    return JSON.parse(localStorage.getItem(KEY) ?? 'null') as Tokens | null
  } catch {
    return null
  }
}

/** Сессию закончил сервер, а не сам пользователь. Об этом нужно сказать на экране. */
let expired = false

export const session = {
  get: read,

  save(tokens: Tokens) {
    expired = false
    localStorage.setItem(KEY, JSON.stringify({ accessToken: tokens.accessToken, refreshToken: tokens.refreshToken }))
    listeners.forEach(notify => notify())
  },

  end(reason: 'logout' | 'expired') {
    expired = reason === 'expired'
    localStorage.removeItem(KEY)
    listeners.forEach(notify => notify())
  },

  wasExpired: () => expired,

  subscribe(listener: () => void): () => void {
    listeners.add(listener)
    return () => listeners.delete(listener)
  },
}

// Вход или выход в соседней вкладке
window.addEventListener('storage', e => {
  if (e.key === KEY) listeners.forEach(notify => notify())
})
