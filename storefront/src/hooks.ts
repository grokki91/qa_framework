import { useCallback, useEffect, useRef, useState } from 'react'

export interface Loaded<T> {
  data: T | null
  error: unknown
  loading: boolean
  reload: () => Promise<void>
  set: (data: T) => void
}

/** Загружает данные при смене key и, если нужно, обновляет их, пока вкладка видна. */
export function useLoad<T>(load: () => Promise<T>, key: string, everyMs?: number): Loaded<T> {
  const [state, setState] = useState<{ key: string; data: T | null; error: unknown }>({ key: '', data: null, error: null })
  const [loading, setLoading] = useState(true)
  const loader = useRef(load)
  loader.current = load
  const generation = useRef(0)

  const reload = useCallback(async () => {
    const current = ++generation.current
    setLoading(true)
    try {
      const data = await loader.current()
      if (current === generation.current) setState({ key, data, error: null })
    } catch (error) {
      if (current === generation.current) setState(s => ({ key, data: s.key === key ? s.data : null, error }))
    } finally {
      if (current === generation.current) setLoading(false)
    }
  }, [key])

  const set = useCallback((data: T) => {
    generation.current++
    setLoading(false)
    setState({ key, data, error: null })
  }, [key])

  useEffect(() => {
    void reload()
    const timer = everyMs ? setInterval(() => { if (document.visibilityState === 'visible') void reload() }, everyMs) : undefined
    return () => {
      // Ответ, который придёт после ухода с экрана, уже не нужен
      generation.current++
      clearInterval(timer)
    }
  }, [reload, everyMs])

  const fresh = state.key === key
  return { data: fresh ? state.data : null, error: fresh ? state.error : null, loading: loading || !fresh, reload, set }
}

/** Выполняет действие по кнопке: не даёт нажать дважды и запоминает ошибку. */
export function useAction() {
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<unknown>(null)
  const running = useRef(false)
  const run = useCallback(async (action: () => Promise<void>) => {
    // Состояние React обновится не сразу, а второе нажатие может прийти раньше
    if (running.current) return
    running.current = true
    setBusy(true)
    setError(null)
    try {
      await action()
    } catch (e) {
      setError(e)
    } finally {
      running.current = false
      setBusy(false)
    }
  }, [])
  return { busy, error, run }
}
