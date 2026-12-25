import { createContext, useCallback, useContext, useEffect, useRef, useState } from 'react'
import type { Stand } from './api'

interface Loaded<T> {
  data: T | null
  error: string | null
  reload: () => Promise<void>
  set: (data: T) => void
}

/** Загружает данные и при необходимости обновляет их, пока вкладка видна. */
export function useLoad<T>(load: () => Promise<T>, key: string, everyMs?: number): Loaded<T> {
  const [state, setState] = useState<{ key: string; data: T | null; error: string | null }>({ key, data: null, error: null })
  const loader = useRef(load)
  loader.current = load
  const generation = useRef(0)

  const reload = useCallback(async () => {
    const current = ++generation.current
    try {
      const data = await loader.current()
      if (current === generation.current) setState({ key, data, error: null })
    } catch (e) {
      if (current === generation.current) setState(s => ({ key, data: s.key === key ? s.data : null, error: message(e) }))
    }
  }, [key])

  const set = useCallback((data: T) => {
    generation.current++
    setState({ key, data, error: null })
  }, [key])

  useEffect(() => {
    void reload()
    if (!everyMs) return
    const timer = setInterval(() => {
      if (document.visibilityState === 'visible') void reload()
    }, everyMs)
    return () => clearInterval(timer)
  }, [reload, everyMs])

  const fresh = state.key === key
  return { data: fresh ? state.data : null, error: fresh ? state.error : null, reload, set }
}

/** Выполняет действие по кнопке: блокирует повторное нажатие и показывает ошибку. */
export function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const run = useCallback(async (action: () => Promise<void>) => {
    setBusy(true)
    setError(null)
    try {
      await action()
    } catch (e) {
      setError(message(e))
    } finally {
      setBusy(false)
    }
  }, [])
  return { busy, error, run }
}

export const StandContext = createContext<Loaded<Stand> | null>(null)

export function useStand(): Loaded<Stand> {
  const stand = useContext(StandContext)
  if (!stand) throw new Error('StandContext не подключён')
  return stand
}

function message(e: unknown): string {
  return e instanceof Error ? e.message : 'Что-то пошло не так.'
}
