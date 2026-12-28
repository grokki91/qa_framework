import type { ReactNode } from 'react'
import { Link, useSearchParams } from 'react-router'
import { useLoad } from '../hooks'
import { api, type OrderSummary, type Page } from '../lib/api'
import { date, money, orderStatus } from '../lib/format'
import { Empty, Loader, Pager } from '../ui'

const statuses = ['NEW', 'PAID', 'ASSEMBLING', 'SHIPPED', 'DELIVERED', 'CANCELLED']

export function OrdersPage() {
  return <OrderList title="Мои заказы" load={api.orders} empty={<Link className="button primary" to="/">Выбрать товары</Link>} link={id => `/orders/${id}`} />
}

export function StatusBadge({ status }: { status: string }) {
  return <span className="status" data-status={status}>{orderStatus(status)}</span>
}

interface ListProps {
  title: string
  load: (params: { status: string; page: number }) => Promise<Page<OrderSummary>>
  link: (id: number) => string
  empty?: ReactNode
  refreshMs?: number
}

/** Список заказов с фильтром по статусу: и для покупателя, и для поддержки. */
export function OrderList({ title, load, link, empty, refreshMs }: ListProps) {
  const [params, setParams] = useSearchParams()
  const status = params.get('status') ?? ''
  const page = Number(params.get('page') ?? 1) - 1
  const orders = useLoad(() => load({ status, page }), `${status} ${page}`, refreshMs)
  return (
    <>
      <div className="catalog-head">
        <h1>{title}</h1>
        <label className="sort">Статус
          <select data-testid="status-filter" value={status} onChange={e => setParams(e.target.value ? { status: e.target.value } : {})}>
            <option value="">Все</option>
            {statuses.map(s => <option key={s} value={s}>{orderStatus(s)}</option>)}
          </select>
        </label>
      </div>
      <Loader of={orders}>
        {o => o.content.length === 0
          ? <Empty title="Заказов нет">{empty}</Empty>
          : (
            <>
              <ul className="orders" data-testid="orders">
                {o.content.map((order, i) => (
                  <li key={i}>
                    <Link to={link(order.id)} data-testid={`order-${order.id}`}>
                      <b>Заказ № {order.id}</b>
                      <span className="soft">{date(order.createdAt)}</span>
                      <StatusBadge status={order.status} />
                      <span className="price">{money(order.total)}</span>
                    </Link>
                  </li>
                ))}
              </ul>
              <Pager page={page} totalPages={o.totalPages} onChange={p => setParams({ ...(status && { status }), page: String(p + 1) })} />
            </>
          )}
      </Loader>
    </>
  )
}
