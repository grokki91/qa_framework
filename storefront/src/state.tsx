import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react'
import { api, type Cart, type User } from './lib/api'
import { session } from './lib/session'

interface Store {
  /** undefined — ещё не знаем, null — не вошёл */
  user: User | null | undefined
  setUser: (user: User) => void
  /** Последний ответ сервера о корзине. По нему же считается число в шапке. */
  cart: Cart | null
  setCart: (cart: Cart) => void
  /** Меняется, когда все показанные данные устарели: экраны загружаются заново. */
  epoch: number
  notice: string | null
  notify: (text: string | null) => void
  /** Проверяет, не сбросили ли стенд, пока вкладка была открыта. */
  checkStand: () => Promise<void>
}

const StoreContext = createContext<Store | null>(null)

export function useStore(): Store {
  const store = useContext(StoreContext)
  if (!store) throw new Error('StoreProvider не подключён')
  return store
}

const CHECK_MS = 15_000

export function StoreProvider({ children }: { children: ReactNode }) {
  const [user, setUserState] = useState<User | null | undefined>(session.get() ? undefined : null)
  const [epoch, setEpoch] = useState(0)
  const [notice, notify] = useState<string | null>(null)
  const [cart, setCart] = useState<Cart | null>(null)
  const known = useRef<User | null>(null)

  const setUser = useCallback((next: User | null) => {
    known.current = next
    setUserState(current => (JSON.stringify(current) === JSON.stringify(next) ? current : next))
  }, [])

  /**
   * После сброса пользователи создаются заново. Готовые учётные записи сохраняют id и токен, но получают новое
   * время создания, а созданные вами исчезают, и сессия заканчивается.
   */
  const checkStand = useCallback(async () => {
    if (!session.get()) return
    try {
      const before = known.current
      const me = await api.me(true)
      if (before && before.id === me.id && before.createdAt !== me.createdAt) {
        notify('Данные стенда сбросили. Всё на экране загружено заново.')
        setEpoch(n => n + 1)
      }
      setUser(me)
    } catch {
      // Конец сессии обрабатывает подписка ниже, а без связи данные покажут ошибку сами
      if (known.current === null && session.get()) setUserState(null)
    }
  }, [setUser])

  // Число товаров в шапке. Ошибку покажет страница корзины
  const userId = user?.id
  useEffect(() => {
    setCart(null)
    if (userId) api.cart().then(setCart, () => {})
  }, [userId, epoch])

  useEffect(() => {
    void checkStand()
    const unsubscribe = session.subscribe(() => {
      if (session.get()) return void checkStand()
      if (session.wasExpired()) notify('Сессия закончилась. Так бывает и после сброса стенда: созданные вами учётные записи удаляются. Войдите снова.')
      setUser(null)
      setEpoch(n => n + 1)
    })
    const whenVisible = () => { if (document.visibilityState === 'visible') void checkStand() }
    const timer = setInterval(whenVisible, CHECK_MS)
    document.addEventListener('visibilitychange', whenVisible)
    return () => {
      unsubscribe()
      clearInterval(timer)
      document.removeEventListener('visibilitychange', whenVisible)
    }
  }, [checkStand, setUser])

  const store = useMemo(() => ({ user, setUser, cart, setCart, epoch, notice, notify, checkStand }), [user, setUser, cart, epoch, notice, checkStand])
  return <StoreContext value={store}>{children}</StoreContext>
}
