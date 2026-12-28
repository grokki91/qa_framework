import { useEffect, useRef, useState, type FormEvent } from 'react'
import { ChatConnection, type ChatState, type ChatView } from './lib/chat'
import { date } from './lib/format'
import { useStore } from './state'

const states: Record<ChatState, string> = {
  connecting: 'Подключаемся…',
  ready: 'На связи',
  broken: 'Связь прервалась, подключаемся снова…',
  refused: 'Чат недоступен',
}

const roles: Record<string, string> = { CUSTOMER: 'покупатель', SUPPORT: 'поддержка', ADMIN: 'администратор' }

/** Чат по заказу. Один и тот же для покупателя и сотрудника. */
export function ChatBox({ orderId }: { orderId: number }) {
  const { user, checkStand } = useStore()
  const [view, setView] = useState<ChatView>({ state: 'connecting', messages: [], pending: [], error: null })
  const [text, setText] = useState('')
  const connection = useRef<ChatConnection | null>(null)
  const list = useRef<HTMLOListElement>(null)
  const { messages, pending, state, error } = view

  useEffect(() => {
    setView({ state: 'connecting', messages: [], pending: [], error: null })
    const chat = new ChatConnection(orderId, setView, () => void checkStand())
    connection.current = chat
    return () => chat.close()
  }, [orderId, checkStand])

  useEffect(() => {
    list.current?.scrollTo({ top: list.current.scrollHeight })
  }, [messages.length, pending.length])

  const submit = (e: FormEvent) => {
    e.preventDefault()
    connection.current?.send(text)
    setText('')
  }

  return (
    <section className="card stack chat" data-testid="chat">
      <div className="chat-head">
        <h2>Чат с поддержкой</h2>
        <p className="live" role="status" data-testid="chat-state" data-state={state === 'ready' ? 'live' : state}>{states[state]}</p>
      </div>
      <ol ref={list} className="messages" data-testid="messages" aria-label="Сообщения" aria-live="polite" tabIndex={0}>
        {messages.length === 0 && pending.length === 0 && <li className="soft">Сообщений пока нет. Напишите первым.</li>}
        {messages.map((m, i) => (
          <li key={i} className={m.author === user?.name && m.role === user.role ? 'bubble mine' : 'bubble'} data-testid="message" data-message-id={m.id} data-role={m.role}>
            <p className="bubble-head"><b>{m.author}</b>, {roles[m.role] ?? m.role}{m.orderId !== orderId && <span className="few">, заказ № {m.orderId}</span>}</p>
            <p className="bubble-text" data-testid="message-text">{m.text}</p>
            <p className="bubble-time">{date(m.createdAt)}</p>
          </li>
        ))}
        {pending.map(p => (
          <li key={p.clientId} className="bubble mine waiting" data-testid="pending-message">
            <p className="bubble-text">{p.text}</p>
            <p className="bubble-time">
              {p.refusal
                ? <>Не отправлено: {p.refusal} <button type="button" className="link" onClick={() => connection.current?.forget(p.clientId)}>Убрать</button></>
                : 'Отправляется…'}
            </p>
          </li>
        ))}
      </ol>
      {error && <div className="note bad" role="alert" data-testid="error" data-code={error.code}><p>{error.detail}</p><p className="code-line" data-testid="error-code">{error.code}</p></div>}
      <form className="chat-form" onSubmit={submit}>
        <input aria-label="Сообщение" placeholder="Сообщение" autoComplete="off" data-testid="chat-input" value={text} onChange={e => setText(e.target.value)} disabled={state === 'refused'} />
        <button type="submit" className="button primary" data-testid="chat-send" disabled={state === 'refused'}>Отправить</button>
      </form>
    </section>
  )
}
