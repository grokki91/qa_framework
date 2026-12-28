import type { OrderStatus } from './api'
import { ApiError, http } from './http'
import { journal } from './journal'
import { SseParser } from './sse'

export interface StatusEvent {
  /** id события SSE */
  id: string | null
  orderId: number
  status: OrderStatus
  note: string | null
  at: string
}

export type StreamState = 'connecting' | 'live' | 'broken' | 'finished' | 'refused'

interface Handlers {
  onEvent: (event: StatusEvent) => void
  onState: (state: StreamState, error?: unknown) => void
  /** Связь оборвалась. Самое время проверить, не сбросили ли стенд. */
  onBreak: () => void
}

const RETRY_MS = 2_000
const RETRY_LIMIT_MS = 15_000
/** Сервер подаёт голос раз в 15 секунд. Если молчит дольше, соединение мертво. */
const SILENCE_MS = 40_000

/**
 * Поток статусов заказа. EventSource не передаёт заголовок Authorization, поэтому поток читается через fetch,
 * а переподключение с Last-Event-ID сделано по тем же правилам. Возвращает функцию, которая закрывает поток.
 */
export function openOrderStream(orderId: string, handlers: Handlers): () => void {
  const stop = new AbortController()
  // С нуля — значит, сразу вся история статусов
  let lastId = '0'
  let failures = 0

  /** @returns продолжать ли подключаться */
  async function connect(): Promise<boolean> {
    const attempt = new AbortController()
    const abort = () => attempt.abort()
    stop.signal.addEventListener('abort', abort)
    let watchdog: ReturnType<typeof setTimeout> | undefined
    const alive = () => {
      clearTimeout(watchdog)
      watchdog = setTimeout(abort, SILENCE_MS)
    }
    try {
      alive()
      const reply = await http<Response>('GET', `/orders/${orderId}/events`, {
        expect: 'stream', signal: attempt.signal, headers: { Accept: 'text/event-stream', 'Last-Event-ID': lastId },
      })
      if (reply.status === 204) {
        handlers.onState('finished')
        return false
      }
      handlers.onState('live')
      failures = 0
      const reader = reply.data.body!.pipeThrough(new TextDecoderStream()).getReader()
      const parser = new SseParser()
      for (;;) {
        const { done, value } = await reader.read()
        if (done) return true
        alive()
        for (const event of parser.push(value)) {
          journal.event('SSE', 'in', `${event.event}, id ${event.id ?? 'нет'}`, event.data)
          if (event.id !== null) lastId = event.id
          if (event.event === 'status') handlers.onEvent({ ...JSON.parse(event.data), id: event.id })
        }
      }
    } catch (e) {
      if (stop.signal.aborted) return false
      if (e instanceof ApiError && e.status >= 400 && e.status < 500) {
        // Отказ сервера повторами не исправить
        handlers.onState('refused', e)
        return false
      }
      failures++
      return true
    } finally {
      clearTimeout(watchdog)
      stop.signal.removeEventListener('abort', abort)
    }
  }

  void (async () => {
    handlers.onState('connecting')
    while (await connect()) {
      if (stop.signal.aborted) return
      handlers.onState('broken')
      await pause(Math.min(RETRY_MS * 2 ** Math.max(0, failures - 1), RETRY_LIMIT_MS), stop.signal)
      if (stop.signal.aborted) return
      handlers.onBreak()
    }
  })()

  return () => stop.abort()
}

function pause(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise(resolve => {
    const timer = setTimeout(resolve, ms)
    signal.addEventListener('abort', () => { clearTimeout(timer); resolve() }, { once: true })
  })
}
