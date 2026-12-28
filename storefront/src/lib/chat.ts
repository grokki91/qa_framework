import { renew } from './http'
import { journal } from './journal'
import { session } from './session'

export interface ChatMessage {
  id: number
  orderId: number
  author: string
  role: string
  clientId: string
  text: string
  createdAt: string
}

interface ServerReply {
  type: string
  orderId?: number
  message?: ChatMessage
  messages?: ChatMessage[]
  code?: string
  detail?: string
}

export interface PendingMessage {
  clientId: string
  text: string
  /** Отказ сервера: такое сообщение больше не отправляется. */
  refusal?: string
}

export type ChatState = 'connecting' | 'ready' | 'broken' | 'refused'

export interface ChatView {
  state: ChatState
  messages: ChatMessage[]
  pending: PendingMessage[]
  error: { code: string; detail: string } | null
}

const RETRY_MS = 1_500
const RETRY_LIMIT_MS = 15_000
const UNAUTHORIZED = 4401

/**
 * Чат заказа. После обрыва входит в комнату заново с номером последнего полученного сообщения, а неподтверждённые
 * сообщения отправляет ещё раз с тем же clientId: сервер узнаёт повтор и не создаёт второе.
 */
export class ChatConnection {
  private view: ChatView = { state: 'connecting', messages: [], pending: [], error: null }
  private socket: WebSocket | null = null
  private lastId = 0
  private failures = 0
  private closed = false
  private timer: ReturnType<typeof setTimeout> | undefined

  constructor(
    private readonly orderId: number,
    private readonly onChange: (view: ChatView) => void,
    private readonly onBreak: () => void,
  ) {
    this.connect()
  }

  send(text: string) {
    const message = { clientId: crypto.randomUUID(), text }
    this.update({ pending: [...this.view.pending, message], error: null })
    if (this.view.state === 'ready') this.post(message)
  }

  forget(clientId: string) {
    this.update({ pending: this.view.pending.filter(p => p.clientId !== clientId) })
  }

  close() {
    this.closed = true
    clearTimeout(this.timer)
    this.socket?.close()
  }

  private connect() {
    const token = session.get()?.accessToken
    if (!token || this.closed) return
    // Свои заголовки WebSocket в браузере не отправить. Номер едет в адресе, а в заголовок его перекладывает nginx
    const correlationId = crypto.randomUUID()
    const socket = new WebSocket(`${location.protocol === 'https:' ? 'wss' : 'ws'}://${location.host}/chat?cid=${correlationId}`)
    this.socket = socket
    socket.onopen = () => {
      journal.event('WebSocket', 'state', `Соединение открыто, id ${correlationId}`)
      this.write({ type: 'auth', token })
    }
    socket.onmessage = event => {
      const reply = JSON.parse(event.data as string) as ServerReply
      journal.event('WebSocket', 'in', reply.type, reply)
      if (reply.type === 'ready') this.write({ type: 'join', orderId: this.orderId, ...(this.lastId > 0 && { after: this.lastId }) })
      else this.receive(reply)
    }
    socket.onclose = event => {
      journal.event('WebSocket', 'state', `Соединение закрыто, код ${event.code}`)
      if (this.closed || socket !== this.socket) return
      void this.reconnect(event.code, token)
    }
  }

  private async reconnect(code: number, token: string) {
    this.update({ state: 'broken' })
    this.failures++
    if (code === UNAUTHORIZED) {
      // Токен истёк, пока соединения не было. Без новой сессии чат не открыть
      try {
        await renew(token)
      } catch {
        if (!session.get()) return
      }
    }
    if (this.closed) return
    this.timer = setTimeout(() => {
      this.onBreak()
      this.connect()
    }, Math.min(RETRY_MS * 2 ** (this.failures - 1), RETRY_LIMIT_MS))
  }

  private receive(reply: ServerReply) {
    if (reply.type === 'joined') {
      this.failures = 0
      this.accept(reply.messages ?? [])
      this.update({ state: 'ready' })
      this.view.pending.filter(p => !p.refusal).forEach(p => this.post(p))
    } else if (reply.type === 'message' && reply.message) {
      this.accept([reply.message])
    } else if (reply.type === 'error') {
      const error = { code: reply.code ?? 'ERROR', detail: reply.detail ?? '' }
      if (this.view.state !== 'ready') {
        this.update({ state: 'refused', error })
        this.close()
        return
      }
      // В ошибке нет clientId, но сервер отвечает по порядку: отказ относится к самому раннему сообщению
      const refused = this.view.pending.find(p => !p.refusal)
      this.update({ error, pending: this.view.pending.map(p => (p === refused ? { ...p, refusal: error.code } : p)) })
    }
  }

  /** Сообщения показываются все, даже повторные и из чужого чата: это ответ сервера, а не наш. */
  private accept(messages: ChatMessage[]) {
    // Чужой номер не двигает границу, иначе после обрыва потерялись бы свои сообщения
    for (const m of messages) if (m.orderId === this.orderId) this.lastId = Math.max(this.lastId, m.id)
    const confirmed = new Set(messages.map(m => m.clientId))
    this.update({ messages: [...this.view.messages, ...messages], pending: this.view.pending.filter(p => !confirmed.has(p.clientId)) })
  }

  private post(message: PendingMessage) {
    this.write({ type: 'message', orderId: this.orderId, clientId: message.clientId, text: message.text })
  }

  private write(message: { type: string } & Record<string, unknown>) {
    this.socket?.send(JSON.stringify(message))
    journal.event('WebSocket', 'out', message.type, message)
  }

  private update(changes: Partial<ChatView>) {
    this.view = { ...this.view, ...changes }
    if (!this.closed || changes.state === 'refused') this.onChange(this.view)
  }
}
