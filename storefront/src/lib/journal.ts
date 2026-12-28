/**
 * Журнал для панели «Под капотом»: что магазин отправил и получил. Живёт только в памяти вкладки.
 * Пароли, токены и номера карт вычёркиваются до записи, поэтому в журнале их нет вовсе.
 */
export interface RequestRecord {
  key: number
  at: Date
  method: string
  path: string
  correlationId: string
  headers: Record<string, string>
  requestBody?: string
  /** null — ответа ещё нет, 0 — ответа не было */
  status: number | null
  ms?: number
  responseBody?: string
  /** Фоновая проверка стенда: в журнале остаётся только последняя. */
  background: boolean
}

export interface EventRecord {
  key: number
  at: Date
  channel: 'SSE' | 'WebSocket'
  direction: 'in' | 'out' | 'state'
  title: string
  body?: string
}

interface Journal {
  requests: readonly RequestRecord[]
  events: readonly EventRecord[]
}

const LIMIT = 100
const MAX_BODY = 6_000
const SECRET = /^(password|currentPassword|newPassword|accessToken|refreshToken|token|cardNumber)$/i
const JWT = /eyJ[\w-]+\.[\w-]+\.[\w-]*/g

let state: Journal = { requests: [], events: [] }
let keys = 0
const listeners = new Set<() => void>()

function publish(next: Partial<Journal>) {
  state = { ...state, ...next }
  listeners.forEach(notify => notify())
}

export function withoutSecrets(value: unknown): unknown {
  if (Array.isArray(value)) return value.map(withoutSecrets)
  if (typeof value === 'string') return value.replace(JWT, '•••')
  if (value === null || typeof value !== 'object') return value
  return Object.fromEntries(Object.entries(value).map(([name, v]) => [name, SECRET.test(name) && v !== null ? '•••' : withoutSecrets(v)]))
}

/** Текст для показа: JSON с отступами, всё остальное — как пришло. */
export function printable(body: unknown): string | undefined {
  if (body === undefined || body === '') return undefined
  let text: string
  try {
    text = JSON.stringify(withoutSecrets(typeof body === 'string' ? JSON.parse(body) : body), null, 2)
  } catch {
    text = String(body).replace(JWT, '•••')
  }
  return text.length > MAX_BODY ? `${text.slice(0, MAX_BODY)}\n… ещё ${text.length - MAX_BODY} символов` : text
}

export const journal = {
  get: () => state,

  subscribe(listener: () => void): () => void {
    listeners.add(listener)
    return () => listeners.delete(listener)
  },

  /** @returns функция, которой сообщают ответ */
  request(record: Pick<RequestRecord, 'method' | 'path' | 'correlationId' | 'headers' | 'background'> & { body?: unknown }) {
    const { body, ...rest } = record
    const key = ++keys
    const startedAt = performance.now()
    const kept = rest.background ? state.requests.filter(r => !r.background) : state.requests
    publish({ requests: [{ ...rest, key, at: new Date(), status: null, requestBody: printable(body) }, ...kept].slice(0, LIMIT) })
    return (status: number, response?: unknown) => {
      const ms = Math.round(performance.now() - startedAt)
      publish({ requests: state.requests.map(r => (r.key === key ? { ...r, status, ms, responseBody: printable(response) } : r)) })
    }
  },

  event(channel: EventRecord['channel'], direction: EventRecord['direction'], title: string, body?: unknown) {
    publish({ events: [{ key: ++keys, at: new Date(), channel, direction, title, body: printable(body) }, ...state.events].slice(0, LIMIT) })
  },

  clear: () => publish({ requests: [], events: [] }),
}
