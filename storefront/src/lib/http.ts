import { journal } from './journal'
import { session, type Tokens } from './session'

export interface FieldProblem {
  field: string
  message: string
}

/** Отказ сервера. Код и текст показываются как есть. status = 0 — ответа не было. */
export class ApiError extends Error {
  constructor(
    readonly status: number,
    readonly code: string,
    message: string,
    readonly fields: FieldProblem[] = [],
    /** По нему ошибку находят в логах сервисов. */
    readonly correlationId?: string,
  ) {
    super(message)
  }

  field(name: string): string | undefined {
    return this.fields.find(f => f.field === name)?.message
  }
}

export interface Reply<T> {
  status: number
  headers: Headers
  data: T
}

export interface RequestOptions {
  body?: unknown
  form?: FormData
  headers?: Record<string, string>
  /** Запрос без токена: вход, регистрация, обновление токена. */
  anonymous?: boolean
  signal?: AbortSignal
  /** Что ждём в ответе. Поток читает вызывающий. */
  expect?: 'json' | 'blob' | 'stream'
  /** Запрос сделал сам магазин, а не пользователь. */
  background?: boolean
}

export const API = '/api/v1'

export async function http<T>(method: string, path: string, options: RequestOptions = {}): Promise<Reply<T>> {
  const token = options.anonymous ? undefined : session.get()?.accessToken
  // Один номер на всё действие: повтор после обновления токена — это то же действие
  const correlationId = crypto.randomUUID()
  let response = await send(method, path, options, correlationId, token)
  if (response.status === 401 && token) {
    // Access-токен живёт 15 минут. Когда он истёк, запрос повторяется с новым
    response = await send(method, path, options, correlationId, await renew(token))
  }
  if (!response.ok) throw await failure(response, correlationId)
  return { status: response.status, headers: response.headers, data: (await parse(response, options)) as T }
}

async function send(method: string, path: string, options: RequestOptions, correlationId: string, token?: string): Promise<Response> {
  const headers = new Headers(options.headers)
  headers.set('X-Correlation-Id', correlationId)
  if (token) headers.set('Authorization', `Bearer ${token}`)
  if (options.body !== undefined) headers.set('Content-Type', 'application/json')
  const answered = journal.request({
    method, path: API + path, correlationId, headers: options.headers ?? {}, background: options.background ?? false,
    body: options.form ? '(файл)' : options.body,
  })
  try {
    const response = await fetch(API + path, {
      method,
      headers,
      body: options.form ?? (options.body === undefined ? undefined : JSON.stringify(options.body)),
      signal: options.signal,
      cache: 'no-store',
    })
    if (response.ok && options.expect === 'stream') answered(response.status, response.status === 204 ? undefined : '(поток SSE)')
    else if (response.ok && options.expect === 'blob') answered(response.status, `(файл ${response.headers.get('Content-Type')})`)
    // Журналу нужна своя копия: тело ответа читается один раз
    else answered(response.status, await response.clone().text())
    return response
  } catch (e) {
    answered(0)
    if (options.signal?.aborted) throw e
    throw new ApiError(0, 'NETWORK_ERROR', 'Нет связи с магазином. Проверьте, что стенд запущен, и попробуйте ещё раз.', [], correlationId)
  }
}

async function parse(response: Response, options: RequestOptions): Promise<unknown> {
  if (options.expect === 'stream') return response
  if (options.expect === 'blob') return response.blob()
  const text = await response.text()
  if (!text) return undefined
  try {
    return JSON.parse(text)
  } catch {
    throw new ApiError(response.status, 'UNREADABLE_RESPONSE', `Ответ не читается: ${text.slice(0, 200)}`)
  }
}

async function failure(response: Response, correlationId: string): Promise<ApiError> {
  const text = await response.text().catch(() => '')
  try {
    const problem = JSON.parse(text)
    return new ApiError(
      response.status, problem.code ?? problem.title ?? `HTTP_${response.status}`,
      problem.detail ?? problem.title ?? 'Сервер не объяснил причину', Array.isArray(problem.errors) ? problem.errors : [], correlationId,
    )
  } catch {
    return new ApiError(response.status, `HTTP_${response.status}`, 'Сервер ответил ошибкой без описания', [], correlationId)
  }
}

let renewing: Promise<string> | null = null

/**
 * Refresh-токен одноразовый, поэтому обновляет его только один запрос, остальные ждут.
 * Между вкладками то же самое делает navigator.locks.
 */
export function renew(expired: string): Promise<string> {
  renewing ??= exclusively(() => exchange(expired)).finally(() => { renewing = null })
  return renewing
}

function exclusively<T>(work: () => Promise<T>): Promise<T> {
  // В браузере без Web Locks остаётся очередь внутри вкладки
  return navigator.locks ? navigator.locks.request('storefront.refresh', work) : work()
}

async function exchange(expired: string): Promise<string> {
  const current = session.get()
  if (!current) throw new ApiError(401, 'UNAUTHORIZED', 'Нужен вход')
  if (current.accessToken !== expired) return current.accessToken
  try {
    const { data } = await http<Tokens>('POST', '/auth/refresh', { anonymous: true, body: { refreshToken: current.refreshToken } })
    session.save(data)
    return data.accessToken
  } catch (e) {
    // Обрыв связи — не повод разлогинивать
    if (e instanceof ApiError && e.status === 401) session.end('expired')
    throw e
  }
}
