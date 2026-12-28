import { Link, useParams } from 'react-router'
import { ProductArt } from '../art'
import { useLoad } from '../hooks'
import { api } from '../lib/api'
import { categoryName, money } from '../lib/format'
import { Loader } from '../ui'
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
            </div>
          </div>
        </>
      )}
    </Loader>
  )
}
