import { useEffect, useRef, useState, type FormEvent } from 'react'
import { Link } from 'react-router'
import { useAction, useLoad } from '../hooks'
import { api, type Cart } from '../lib/api'
import { money } from '../lib/format'
import { useStore } from '../state'
import { Empty, ErrorNote, Loader } from '../ui'

export function CartPage() {
  const { setCart } = useStore()
  const cart = useLoad(api.cart, 'cart')
  const { busy, error, run } = useAction()
  const show = (next: Cart) => {
    cart.set(next)
    setCart(next)
  }
  // Число в шапке могло устареть, например после заказа в другой вкладке
  useEffect(() => { if (cart.data) setCart(cart.data) }, [cart.data, setCart])
  const change = (action: () => Promise<Cart>) => run(async () => show(await action()))

  return (
    <>
      <h1>Корзина</h1>
      <Loader of={cart}>
        {c => c.items.length === 0
          ? <Empty title="Корзина пуста"><Link className="button primary" to="/">Выбрать товары</Link></Empty>
          : (
            <div className="with-side">
              <div className="stack">
                <ErrorNote error={error} />
                <ul className="lines" data-testid="cart-items">
                  {c.items.map((item, i) => (
                    <li key={i} data-testid={`cart-item-${item.productId}`}>
                      <div>
                        <Link to={`/products/${item.productId}`}>{item.name}</Link>
                        <p className="soft">{money(item.unitPrice)} за штуку</p>
                      </div>
                      <Quantity name={item.name} value={item.quantity} busy={busy} onChange={q => change(() => api.changeQuantity(item.productId, q))} />
                      <p className="line-total" data-testid="line-total">{money(item.lineTotal)}</p>
                      <button type="button" className="link" aria-label={`Удалить: ${item.name}`} data-testid="remove" disabled={busy} onClick={() => change(() => api.removeFromCart(item.productId))}>Удалить</button>
                    </li>
                  ))}
                </ul>
              </div>
              <aside className="card stack">
                <Coupon cart={c} busy={busy} onApply={code => change(() => api.applyCoupon(code))} onRemove={() => change(api.removeCoupon)} />
                <Sums of={c} />
                <Link className="button primary wide" to="/checkout" data-testid="to-checkout">Оформить заказ</Link>
              </aside>
            </div>
          )}
      </Loader>
    </>
  )
}

/** Суммы пришли с сервера. Здесь ничего не пересчитывается. */
export function Sums({ of }: { of: { subtotal: number; discount: number; deliveryFee: number; total: number; couponCode: string | null } }) {
  return (
    <dl className="sums">
      <div><dt>Товары</dt><dd data-testid="subtotal">{money(of.subtotal)}</dd></div>
      <div><dt>Скидка{of.couponCode && ` по купону ${of.couponCode}`}</dt><dd data-testid="discount">{money(of.discount)}</dd></div>
      <div><dt>Доставка</dt><dd data-testid="delivery-fee">{money(of.deliveryFee)}</dd></div>
      <div className="sum-total"><dt>Итого</dt><dd data-testid="total">{money(of.total)}</dd></div>
    </dl>
  )
}

function Quantity({ name, value, busy, onChange }: { name: string; value: number; busy: boolean; onChange: (quantity: number) => Promise<void> }) {
  const [text, setText] = useState(String(value))
  const current = useRef(value)
  current.current = value
  useEffect(() => setText(String(value)), [value])
  const apply = () => {
    // Отказ сервера не меняет корзину: поле возвращается к тому, что в ней есть
    if (Number(text) !== value) void onChange(Number(text)).then(() => setText(String(current.current)))
  }
  return (
    <form className="quantity" onSubmit={e => { e.preventDefault(); apply() }} noValidate>
      <button type="button" aria-label={`Меньше: ${name}`} data-testid="less" disabled={busy || value <= 1} onClick={() => void onChange(value - 1)}>−</button>
      <input type="number" step="any" aria-label={`Количество: ${name}`} data-testid="item-quantity" value={text} onChange={e => setText(e.target.value)} onBlur={apply} />
      <button type="button" aria-label={`Больше: ${name}`} data-testid="more" disabled={busy} onClick={() => void onChange(value + 1)}>+</button>
    </form>
  )
}

function Coupon({ cart, busy, onApply, onRemove }: { cart: Cart; busy: boolean; onApply: (code: string) => Promise<void>; onRemove: () => Promise<void> }) {
  const [code, setCode] = useState('')
  if (cart.couponCode) {
    return (
      <p className="coupon" data-testid="coupon-applied">
        <span>Купон <b>{cart.couponCode}</b></span>
        <button type="button" className="link" data-testid="coupon-remove" disabled={busy} onClick={() => void onRemove()}>Убрать</button>
      </p>
    )
  }
  const submit = (e: FormEvent) => {
    e.preventDefault()
    void onApply(code.trim())
  }
  return (
    <form className="coupon" onSubmit={submit}>
      <input aria-label="Код купона" placeholder="Код купона" autoComplete="off" data-testid="coupon" value={code} onChange={e => setCode(e.target.value)} />
      <button type="submit" className="button" data-testid="coupon-apply" disabled={busy}>Применить</button>
    </form>
  )
}
