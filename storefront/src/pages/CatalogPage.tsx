import { useEffect, useState, type FormEvent } from 'react'
import { Link, useSearchParams } from 'react-router'
import { ProductArt } from '../art'
import { useLoad } from '../hooks'
import { api, type Product } from '../lib/api'
import { categoryName, money, plural } from '../lib/format'
import { Empty, ErrorNote, Pager } from '../ui'

const PAGE_SIZE = 12

const sorts = [
  { value: 'id', label: 'Сначала старые' },
  { value: 'id,desc', label: 'Сначала новые' },
  { value: 'price,asc', label: 'Сначала дешёвые' },
  { value: 'price,desc', label: 'Сначала дорогие' },
  { value: 'name,asc', label: 'По названию, А–Я' },
  { value: 'name,desc', label: 'По названию, Я–А' },
]

/** Все условия лежат в адресе: страницу можно обновить или отправить ссылкой. */
export function CatalogPage() {
  const [params, setParams] = useSearchParams()
  const value = (name: string) => params.get(name) ?? ''
  const page = Number(params.get('page') ?? 1) - 1
  const products = useLoad(() => api.products({
    q: value('q'), category: value('category'), minPrice: value('minPrice'), maxPrice: value('maxPrice'),
    sort: value('sort'), page, size: PAGE_SIZE,
  }), params.toString())
  const categories = useLoad(api.categories, 'categories')

  const change = (changes: Record<string, string>) => {
    const next = new URLSearchParams(params)
    next.delete('page')
    for (const [name, v] of Object.entries(changes)) {
      if (v) next.set(name, v)
      else next.delete(name)
    }
    setParams(next)
  }

  return (
    <>
      <div className="catalog-head">
        <h1>{value('q') ? `Поиск: ${value('q')}` : value('category') ? categoryName(value('category')) : 'Каталог'}</h1>
        {products.data && <p className="soft" data-testid="total">{plural(products.data.totalElements, 'товар', 'товара', 'товаров')}</p>}
      </div>
      <div className="chips" role="group" aria-label="Категории">
        <button type="button" aria-pressed={!value('category')} data-testid="category-all" onClick={() => change({ category: '' })}>Все</button>
        {categories.data?.map(c => (
          <button key={c} type="button" aria-pressed={value('category') === c} data-testid={`category-${c}`} onClick={() => change({ category: c })}>{categoryName(c)}</button>
        ))}
      </div>
      <div className="filters">
        <PriceFilter min={value('minPrice')} max={value('maxPrice')} onApply={(minPrice, maxPrice) => change({ minPrice, maxPrice })} />
        <label className="sort">Сортировка
          <select data-testid="sort" value={value('sort') || 'id'} onChange={e => change({ sort: e.target.value })}>
            {sorts.map(s => <option key={s.value} value={s.value}>{s.label}</option>)}
          </select>
        </label>
      </div>
      <ErrorNote error={products.error ?? categories.error} onRetry={() => { void products.reload(); void categories.reload() }} />
      {products.data
        ? products.data.content.length === 0
          ? <Empty title="Ничего не нашлось"><p>Измените запрос или фильтры.</p><Link className="button" to="/" data-testid="reset-filters">Показать все товары</Link></Empty>
          : <ul className="grid" aria-busy={products.loading} data-testid="products">{products.data.content.map((p, i) => <Card key={i} product={p} />)}</ul>
        : !products.error && <Skeleton />}
      {products.data && (
        <Pager page={page} totalPages={products.data.totalPages} onChange={p => {
          const next = new URLSearchParams(params)
          next.set('page', String(p + 1))
          setParams(next)
          window.scrollTo(0, 0)
        }} />
      )}
    </>
  )
}

function Card({ product }: { product: Product }) {
  return (
    <li className="product" data-testid="product-card" data-id={product.id}>
      <Link to={`/products/${product.id}`} data-testid={`product-${product.id}`}>
        <ProductArt name={product.name} category={product.category} />
        <span className="price">{money(product.price)}</span>
        <span className="product-name">{product.name}</span>
      </Link>
      <Stock count={product.stock} />
    </li>
  )
}

/** Число с сервера видно всегда, даже если оно странное. */
export function Stock({ count }: { count: number }) {
  return <span className={count > 5 ? 'soft' : 'few'} data-testid="stock">{count > 0 ? `В наличии: ${count}` : `Нет в наличии: ${count}`}</span>
}

function PriceFilter({ min, max, onApply }: { min: string; max: string; onApply: (min: string, max: string) => void }) {
  const [from, setFrom] = useState(min)
  const [to, setTo] = useState(max)
  useEffect(() => { setFrom(min); setTo(max) }, [min, max])
  const submit = (e: FormEvent) => {
    e.preventDefault()
    onApply(from.trim().replace(',', '.'), to.trim().replace(',', '.'))
  }
  return (
    <form className="price-filter" onSubmit={submit}>
      <span>Цена</span>
      <input inputMode="decimal" aria-label="Цена от" placeholder="от" data-testid="min-price" value={from} onChange={e => setFrom(e.target.value)} />
      <input inputMode="decimal" aria-label="Цена до" placeholder="до" data-testid="max-price" value={to} onChange={e => setTo(e.target.value)} />
      <button type="submit" className="button small" data-testid="apply-price">Показать</button>
    </form>
  )
}

function Skeleton() {
  return (
    <div role="status" data-testid="loading">
      <span className="visually-hidden">Загружаем товары…</span>
      <ul className="grid" aria-hidden="true">{Array.from({ length: 8 }, (_, i) => <li key={i} className="product skeleton"><span className="art" /><i /><i /></li>)}</ul>
    </div>
  )
}
