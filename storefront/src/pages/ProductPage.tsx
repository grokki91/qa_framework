import { useState, type FormEvent } from 'react'
import { Link, useNavigate, useParams } from 'react-router'
import { ProductArt } from '../art'
import { useAction, useLoad } from '../hooks'
import { api, type Product } from '../lib/api'
import { categoryName, money } from '../lib/format'
import { useStore } from '../state'
import { ErrorNote, fieldError, Loader, TextArea } from '../ui'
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
          <Reviews productId={p.id} />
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

/** Текст отзыва выводится только как текст, что бы в нём ни было. */
function Reviews({ productId }: { productId: number }) {
  const { user } = useStore()
  const reviews = useLoad(() => api.reviews(productId), String(productId))
  return (
    <section className="reviews">
      <h2>Отзывы</h2>
      <div className="with-side">
        <Loader of={reviews}>
          {list => list.length === 0
            ? <p className="soft" data-testid="no-reviews">Отзывов пока нет.</p>
            : (
              <ul className="stack" data-testid="reviews">
                {list.map((r, i) => (
                  <li key={i} className="review" data-testid="review">
                    <p><b>{r.author}</b> <Stars rating={r.rating} /></p>
                    <p data-testid="review-text">{r.text}</p>
                  </li>
                ))}
              </ul>
            )}
        </Loader>
        {user
          ? <ReviewForm productId={productId} onAdded={reviews.reload} />
          : <p className="note"><span><Link to={`/login?next=/products/${productId}`}>Войдите</Link>, чтобы оставить отзыв.</span></p>}
      </div>
    </section>
  )
}

function Stars({ rating }: { rating: number }) {
  return <span className="stars" role="img" aria-label={`Оценка ${rating} из 5`}>{'★'.repeat(Math.max(0, Math.min(5, rating)))}<i>{'★'.repeat(Math.max(0, 5 - rating))}</i></span>
}

function ReviewForm({ productId, onAdded }: { productId: number; onAdded: () => Promise<void> }) {
  const [rating, setRating] = useState('5')
  const [text, setText] = useState('')
  const { busy, error, run } = useAction()
  const submit = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => {
      await api.addReview(productId, { rating: Number(rating), text })
      setText('')
      await onAdded()
    })
  }
  return (
    <form className="card stack" onSubmit={submit} noValidate>
      <h3>Ваш отзыв</h3>
      <label className="sort">Оценка
        <select data-testid="review-rating" value={rating} onChange={e => setRating(e.target.value)}>
          {[5, 4, 3, 2, 1].map(n => <option key={n} value={n}>{n}</option>)}
        </select>
      </label>
      <TextArea label="Отзыв" data-testid="review-input" value={text} onChange={e => setText(e.target.value)} error={fieldError(error, 'text')} />
      <ErrorNote error={error} />
      <button type="submit" className="button" data-testid="review-submit" disabled={busy}>Отправить</button>
    </form>
  )
}
