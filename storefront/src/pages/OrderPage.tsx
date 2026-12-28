import { useCallback, useEffect, useRef, useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router'
import { ChatBox } from '../chat'
import { useAction, useLoad } from '../hooks'
import { api, type Order } from '../lib/api'
import { date, deliveryStatus, money, orderStatus } from '../lib/format'
import { openOrderStream, type StatusEvent, type StreamState } from '../lib/orderStream'
import { useStore } from '../state'
import { ErrorNote, Field, fieldError, Loader } from '../ui'
import { Sums } from './CartPage'
import { StatusBadge } from './OrdersPage'

const steps = ['NEW', 'PAID', 'ASSEMBLING', 'SHIPPED', 'DELIVERED']

/** Служба доставки узнаёт о новом статусе через Kafka, чуть позже магазина. */
const TRACKING_DELAYS_MS = [0, 1_500, 5_000]

export function OrderPage() {
  const id = useParams().id!
  const { checkStand } = useStore()
  const order = useLoad(() => api.order(id), id)
  const tracking = useLoad(() => api.tracking(Number(id)), id)
  const [events, setEvents] = useState<StatusEvent[]>([])
  const [stream, setStream] = useState<{ state: StreamState; error?: unknown }>({ state: 'connecting' })
  const timers = useRef<ReturnType<typeof setTimeout>[]>([])

  const orderReload = order.reload
  const trackingReload = tracking.reload
  const refresh = useCallback(() => {
    timers.current.forEach(clearTimeout)
    timers.current = TRACKING_DELAYS_MS.map(ms => setTimeout(() => void trackingReload(), ms))
    void orderReload()
  }, [orderReload, trackingReload])

  useEffect(() => {
    setEvents([])
    const close = openOrderStream(id, {
      onEvent: event => {
        setEvents(all => [...all, event])
        refresh()
      },
      onState: (state, error) => setStream({ state, error }),
      onBreak: () => void checkStand(),
    })
    return () => {
      close()
      timers.current.forEach(clearTimeout)
    }
  }, [id, refresh, checkStand])

  return (
    <Loader of={order}>
      {o => (
        <>
          <nav className="crumbs" aria-label="Путь"><Link to="/orders">Мои заказы</Link></nav>
          <OrderHead order={o} />
          <LiveNote state={stream.state} />
          <ErrorNote error={stream.error} />
          <div className="with-side">
            <div className="stack">
              {o.status === 'NEW' && <Payment order={o} onPaid={order.set} />}
              <OrderDetails order={o} />
              <ChatBox orderId={o.id} />
            </div>
            <aside className="stack">
              <section className="card stack">
                <h2>Доставка</h2>
                <Loader of={tracking}>
                  {t => (
                    <div data-testid="tracking" data-status={t.delivery?.status ?? ''}>
                      {t.delivery
                        ? <><p><b>{deliveryStatus(t.delivery.status)}</b></p><p className="soft">Обновлено {date(t.delivery.updatedAt)}</p></>
                        : <p>{t.deliveryAvailable ? 'Служба доставки ещё не знает об этом заказе.' : 'Служба доставки не отвечает.'}</p>}
                    </div>
                  )}
                </Loader>
                <button type="button" className="button small" data-testid="refresh-tracking" onClick={() => void trackingReload()}>Обновить</button>
              </section>
              <History orderId={o.id} events={events} />
              <Cancel order={o} onCancelled={order.set} />
            </aside>
          </div>
        </>
      )}
    </Loader>
  )
}

export function OrderHead({ order }: { order: Order }) {
  const reached = steps.indexOf(order.status)
  return (
    <>
      <div className="order-head">
        <h1 data-testid="order-title">Заказ № {order.id}</h1>
        <span data-testid="order-status" data-status={order.status} aria-live="polite"><StatusBadge status={order.status} /></span>
        <span className="soft">от {date(order.createdAt)}</span>
      </div>
      {reached >= 0 && (
        <ol className="steps" aria-label="Путь заказа">
          {steps.map((s, i) => <li key={s} data-done={i <= reached || undefined} aria-current={i === reached ? 'step' : undefined}>{orderStatus(s)}</li>)}
        </ol>
      )}
    </>
  )
}

const live: Record<StreamState, string> = {
  connecting: 'Подключаемся к обновлениям…',
  live: 'Статус обновляется сам',
  broken: 'Связь прервалась, подключаемся снова…',
  finished: 'Заказ завершён, новых статусов не будет',
  refused: 'Магазин отказал в обновлениях',
}

function LiveNote({ state }: { state: StreamState }) {
  return <p className="live" role="status" data-testid="stream-state" data-state={state}>{live[state]}</p>
}

export function OrderDetails({ order }: { order: Order }) {
  return (
    <section className="card stack">
      <h2>Состав</h2>
      <ul className="lines" data-testid="order-items">
        {order.items.map((item, i) => (
          <li key={i}>
            <div>
              <Link to={`/products/${item.productId}`}>{item.name}</Link>
              <p className="soft">{money(item.unitPrice)} × {item.quantity}</p>
            </div>
            <p className="line-total">{money(item.lineTotal)}</p>
          </li>
        ))}
      </ul>
      <Sums of={order} />
      <dl className="facts">
        <div><dt>Адрес</dt><dd data-testid="order-address">{order.address}</dd></div>
        {order.comment !== null && <div><dt>Комментарий</dt><dd data-testid="order-comment">{order.comment}</dd></div>}
      </dl>
    </section>
  )
}

function Payment({ order, onPaid }: { order: Order; onPaid: (order: Order) => void }) {
  const [card, setCard] = useState('')
  const { busy, error, run } = useAction()
  const submit = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => onPaid(await api.pay(order.id, card.replace(/\s/g, ''))))
  }
  return (
    <section className="card stack">
      <h2>Оплата</h2>
      <form className="stack" onSubmit={submit} noValidate>
        <Field label="Номер карты" inputMode="numeric" autoComplete="off" placeholder="0000 0000 0000 0000" data-testid="card" value={card} onChange={e => setCard(e.target.value)} error={fieldError(error, 'cardNumber')} />
        <p className="hint">
          Тестовые карты: <button type="button" className="link" data-testid="card-good" onClick={() => setCard('4242 4242 4242 4242')}>4242 4242 4242 4242</button> проходит, <button type="button" className="link" data-testid="card-bad" onClick={() => setCard('4000 0000 0000 0002')}>4000 0000 0000 0002</button> банк отклоняет.
        </p>
        <ErrorNote error={error} />
        <button type="submit" className="button primary" data-testid="pay" disabled={busy}>Оплатить {money(order.total)}</button>
      </form>
    </section>
  )
}

/** Кнопка есть до самого конца пути: можно ли отменить заказ, решает магазин. */
function Cancel({ order, onCancelled }: { order: Order; onCancelled: (order: Order) => void }) {
  const { busy, error, run } = useAction()
  if (order.status === 'DELIVERED' || order.status === 'CANCELLED') return null
  return (
    <>
      <ErrorNote error={error} />
      <button type="button" className="button danger" data-testid="cancel" disabled={busy} onClick={() => void run(async () => onCancelled(await api.cancel(order.id)))}>Отменить заказ</button>
    </>
  )
}

/** Всё, что прислал поток, в том порядке, в котором прислал. */
function History({ orderId, events }: { orderId: number; events: StatusEvent[] }) {
  if (events.length === 0) return null
  return (
    <section className="card stack">
      <h2>История</h2>
      <ol className="history" data-testid="history">
        {events.map((e, i) => (
          <li key={i} data-testid="history-event" data-status={e.status} data-event-id={e.id}>
            <b>{orderStatus(e.status)}</b>
            {e.orderId !== orderId && <span className="few">Заказ № {e.orderId}</span>}
            <span className="soft">{date(e.at)}</span>
            {e.note && <span>{e.note}</span>}
          </li>
        ))}
      </ol>
    </section>
  )
}
