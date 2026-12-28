import { useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router'
import { ChatBox } from '../chat'
import { useAction, useLoad } from '../hooks'
import { api, type Order } from '../lib/api'
import { orderStatus } from '../lib/format'
import { ErrorNote, Loader } from '../ui'
import { OrderDetails, OrderHead } from './OrderPage'
import { OrderList } from './OrdersPage'

/** Поток SSE открыт только владельцу заказа, поэтому сотрудник видит свежие данные через опрос. */
const REFRESH_MS = 5_000

export function SupportPage() {
  return <OrderList title="Заказы покупателей" load={api.allOrders} link={id => `/support/orders/${id}`} refreshMs={REFRESH_MS} />
}

export function SupportOrderPage() {
  const id = useParams().id!
  const order = useLoad(() => api.order(id), id, REFRESH_MS)
  return (
    <Loader of={order}>
      {o => (
        <>
          <nav className="crumbs" aria-label="Путь"><Link to="/support">Заказы покупателей</Link></nav>
          <OrderHead order={o} />
          <div className="with-side">
            <div className="stack">
              <OrderDetails order={o} />
              <ChatBox orderId={o.id} />
            </div>
            <aside><StatusForm key={o.status} order={o} onChanged={order.set} /></aside>
          </div>
        </>
      )}
    </Loader>
  )
}

const next: Record<string, string> = { NEW: 'PAID', PAID: 'ASSEMBLING', ASSEMBLING: 'SHIPPED', SHIPPED: 'DELIVERED' }

/** Предлагает следующий шаг, но выбрать можно любой: правильность перехода проверяет магазин. */
function StatusForm({ order, onChanged }: { order: Order; onChanged: (order: Order) => void }) {
  const [status, setStatus] = useState(next[order.status] ?? order.status)
  const { busy, error, run } = useAction()
  const submit = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => onChanged(await api.changeStatus(order.id, status)))
  }
  return (
    <form className="card stack" onSubmit={submit}>
      <h2>Сменить статус</h2>
      <select aria-label="Новый статус" data-testid="next-status" value={status} onChange={e => setStatus(e.target.value)}>
        {['NEW', 'PAID', 'ASSEMBLING', 'SHIPPED', 'DELIVERED', 'CANCELLED'].map(s => <option key={s} value={s}>{orderStatus(s)}</option>)}
      </select>
      <ErrorNote error={error} />
      <button type="submit" className="button primary" data-testid="change-status" disabled={busy}>Сменить</button>
      <p className="hint">«Оплачен» ставит только оплата покупателя.</p>
    </form>
  )
}
