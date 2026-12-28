import { useState, type FormEvent } from 'react'
import { Link, useNavigate } from 'react-router'
import { useAction, useLoad } from '../hooks'
import { api } from '../lib/api'
import { checkoutKey } from '../lib/checkout'
import { money } from '../lib/format'
import { useStore } from '../state'
import { Empty, ErrorNote, fieldError, Loader, TextArea } from '../ui'
import { Sums } from './CartPage'

export function CheckoutPage() {
  const navigate = useNavigate()
  const { setCart, notify } = useStore()
  const cart = useLoad(api.cart, 'cart')
  const [address, setAddress] = useState('')
  const [comment, setComment] = useState('')
  const { busy, error, run } = useAction()

  const submit = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => {
      try {
        const { order, replayed } = await api.placeOrder({ address, comment: comment || null }, checkoutKey.get())
        checkoutKey.finish()
        if (replayed) notify('Этот заказ уже был оформлен: магазин узнал повтор по Idempotency-Key.')
        api.cart().then(setCart, () => {})
        navigate(`/orders/${order.id}`, { replace: true })
      } catch (e) {
        checkoutKey.finishIfRefused(e)
        throw e
      }
    })
  }

  return (
    <>
      <h1>Оформление заказа</h1>
      <Loader of={cart}>
        {/* Пока идёт повтор, корзина уже может быть пустой: форма остаётся, чтобы было чем повторить */}
        {c => c.items.length === 0 && !busy && !error
          ? <Empty title="Корзина пуста"><Link className="button" to="/orders">Посмотреть заказы</Link></Empty>
          : (
            <form className="with-side" onSubmit={submit} noValidate>
              <div className="card stack">
                <TextArea label="Адрес доставки" autoComplete="street-address" data-testid="address" value={address} onChange={e => setAddress(e.target.value)} error={fieldError(error, 'address')} />
                <TextArea label="Комментарий" hint="Необязательно. Сотрудники магазина его не видят" data-testid="comment" value={comment} onChange={e => setComment(e.target.value)} error={fieldError(error, 'comment')} />
              </div>
              <aside className="card stack">
                <ul className="brief">{c.items.map((item, i) => <li key={i}><span>{item.name} × {item.quantity}</span><span>{money(item.lineTotal)}</span></li>)}</ul>
                <Sums of={c} />
                <ErrorNote error={error} />
                <button type="submit" className="button primary wide" data-testid="place-order" disabled={busy}>{busy ? 'Оформляем…' : 'Заказать'}</button>
                <p className="hint">Оплатить можно на следующем шаге.</p>
              </aside>
            </form>
          )}
      </Loader>
    </>
  )
}
