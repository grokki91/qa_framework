import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ProductArt } from '../art'
import { useAction, useLoad } from '../hooks'
import { api, type Product } from '../lib/api'
import { categoryName, money } from '../lib/format'
import { useStore } from '../state'
import { ErrorNote, Loader } from '../ui'
import { Stock } from './CatalogPage'

export function ProductPage() {
  const id = useParams().id!
  const product = useLoad(() => api.product(id), id)
  return (
    <Loader of={product}>
      {p => (
        <>
          <nav className="crumbs" aria-label="Путь"><Link to="/">Каталог</Link><Link to={`/?category=${encodeURIComponent(p.category)}`}>{categoryName(p.category)}</Link></nav>
          <div className="product-page">
            <ProductArt name={p.name} category={p.category} />
            <div className="stack">
              <h1 data-testid="product-name">{p.name}</h1>
              <p>{p.description}</p>
              <p className="soft">Артикул {p.sku}</p>
              <p className="price big" data-testid="product-price">{money(p.price)}</p>
              <Stock count={p.stock} />
              <AddToCart product={p} />
            </div>
          </div>
        </>
      )}
    </Loader>
  )
}

/** Количество не ограничено на экране: пределы проверяет сервер, и его ответ должен быть виден. */
function AddToCart({ product }: { product: Product }) {
  const { user, setCart } = useStore()
  const navigate = useNavigate()
  const [quantity, setQuantity] = useState('1')
  const [added, setAdded] = useState(false)
  const { busy, error, run } = useAction()

  const submit = (e: FormEvent) => {
    e.preventDefault()
    if (!user) return void navigate(`/login?next=/products/${product.id}`)
    setAdded(false)
    void run(async () => {
      setCart(await api.addToCart(product.id, Number(quantity)))
      setAdded(true)
    })
  }

  return (
    <form className="stack" onSubmit={submit} noValidate>
      <div className="buy">
        <input type="number" step="any" aria-label="Количество" data-testid="quantity" value={quantity} onChange={e => setQuantity(e.target.value)} />
        <button type="submit" className="button primary" data-testid="add-to-cart" disabled={busy}>В корзину</button>
      </div>
      {added && <p className="note good" role="status" data-testid="added">Добавлено. <Link to="/cart">Перейти в корзину</Link></p>}
      <ErrorNote error={error} />
    </form>
  )
}
