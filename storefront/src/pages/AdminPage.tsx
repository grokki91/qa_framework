import { useState, type FormEvent } from 'react'
import { NavLink, useParams } from 'react-router'
import { useAction, useLoad } from '../hooks'
import { api, type Product } from '../lib/api'
import { categoryName, money } from '../lib/format'
import { Empty, ErrorNote, Field, fieldError, Loader, Pager, TextArea } from '../ui'

export function AdminPage() {
  const { tab } = useParams()
  return (
    <>
      <h1>Администратор</h1>
      <nav className="tabs admin-tabs" aria-label="Разделы">
        <NavLink to="/admin" end data-testid="tab-summary">Сводка</NavLink>
        <NavLink to="/admin/products" data-testid="tab-products">Товары</NavLink>
        <NavLink to="/admin/customers" data-testid="tab-customers">Клиенты</NavLink>
      </nav>
      {tab === 'products' ? <Products /> : tab === 'customers' ? <Customers /> : tab ? <Empty title="Такого раздела нет" /> : <Summary />}
    </>
  )
}

function Summary() {
  const summary = useLoad(api.summary, 'summary')
  return (
    <Loader of={summary}>
      {s => (
        <dl className="tiles" data-testid="summary">
          <div><dt>Покупатели</dt><dd data-testid="summary-customers">{s.customers}</dd></div>
          <div><dt>Заказы</dt><dd data-testid="summary-orders">{s.orders}</dd></div>
          <div><dt>Выручка</dt><dd data-testid="summary-revenue">{money(s.revenue)}</dd></div>
          <div><dt>Закончились</dt><dd data-testid="summary-sold-out">{s.soldOutProducts}</dd></div>
        </dl>
      )}
    </Loader>
  )
}

function Customers() {
  const customers = useLoad(api.customers, 'customers')
  return (
    <Loader of={customers}>
      {list => (
        <div className="table-scroll">
          <table data-testid="customers">
            <thead><tr><th>Имя</th><th>Email</th><th>Телефон</th></tr></thead>
            <tbody>{list.map((c, i) => <tr key={i}><td>{c.name}</td><td>{c.email}</td><td>{c.phone ?? '—'}</td></tr>)}</tbody>
          </table>
        </div>
      )}
    </Loader>
  )
}

type Editing = { product: Product; etag: string | null } | 'new' | null

function Products() {
  const [page, setPage] = useState(0)
  const products = useLoad(() => api.products({ page, size: 20, sort: 'id,desc' }), `${page}`)
  const [editing, setEditing] = useState<Editing>(null)
  const { busy, error, run } = useAction()
  const edit = (id: number) => run(async () => setEditing(await api.productForEdit(id)))

  return (
    <div className="stack admin-products">
      {editing
        ? (
          <ProductForm
            key={editing === 'new' ? 'new' : `${editing.product.id} ${editing.etag}`} editing={editing} onClose={() => setEditing(null)}
            onReload={editing === 'new' ? undefined : () => edit(editing.product.id)}
            onSaved={async () => { setEditing(null); await products.reload() }}
          />
        )
        : <button type="button" className="button primary" data-testid="new-product" onClick={() => setEditing('new')}>Добавить товар</button>}
      <ErrorNote error={error} />
      <Loader of={products}>
        {p => (
          <>
            <div className="table-scroll">
              <table data-testid="admin-products">
                <thead><tr><th>Артикул</th><th>Название</th><th>Категория</th><th className="num">Цена</th><th className="num">Остаток</th><th><span className="visually-hidden">Действия</span></th></tr></thead>
                <tbody>
                  {p.content.map((item, i) => (
                    <tr key={i} data-testid={`row-${item.sku}`}>
                      <td><code>{item.sku}</code></td><td>{item.name}</td><td>{categoryName(item.category)}</td>
                      <td className="num">{money(item.price)}</td><td className="num">{item.stock}</td>
                      <td className="row-actions">
                        <button type="button" className="link" aria-label={`Изменить: ${item.name}`} data-testid="edit" disabled={busy} onClick={() => void edit(item.id)}>Изменить</button>
                        <button
                          type="button" className="link" aria-label={`Снять с продажи: ${item.name}`} data-testid="delete" disabled={busy}
                          onClick={() => { if (confirm(`Снять с продажи «${item.name}»?`)) void run(async () => { await api.deleteProduct(item.id); await products.reload() }) }}
                        >Снять</button>
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pager page={page} totalPages={p.totalPages} onChange={setPage} />
          </>
        )}
      </Loader>
    </div>
  )
}

interface FormProps {
  editing: Exclude<Editing, null>
  onClose: () => void
  onReload?: () => Promise<void>
  onSaved: () => Promise<void>
}

/** ETag запоминается при открытии формы и уходит в If-Match: чужую правку так не затереть. */
function ProductForm({ editing, onClose, onReload, onSaved }: FormProps) {
  const initial = editing === 'new' ? null : editing.product
  const [draft, setDraft] = useState({
    sku: initial?.sku ?? '', name: initial?.name ?? '', description: initial?.description ?? '', category: initial?.category ?? '',
    price: String(initial?.price ?? ''), stock: String(initial?.stock ?? ''),
  })
  const { busy, error, run } = useAction()
  const field = (name: keyof typeof draft) => ({
    value: draft[name], 'data-testid': `product-${name}-input`, error: fieldError(error, name),
    onChange: (e: { target: { value: string } }) => setDraft({ ...draft, [name]: e.target.value }),
  })
  const submit = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => {
      const number = (text: string) => Number(text.trim().replace(',', '.') || NaN)
      const body = { ...draft, price: number(draft.price), stock: number(draft.stock) }
      if (editing === 'new') await api.createProduct(body)
      else await api.updateProduct(editing.product.id, editing.etag, body)
      await onSaved()
    })
  }
  return (
    <form className="card stack" onSubmit={submit} noValidate data-testid="product-form">
      <h2>{initial ? initial.name : 'Новый товар'}</h2>
      {editing !== 'new' && <p className="hint">Версия <code data-testid="etag">{editing.etag ?? 'не пришла'}</code></p>}
      <div className="form-grid">
        <Field label="Артикул" {...field('sku')} />
        <Field label="Название" {...field('name')} />
        <Field label="Категория" hint="Код: electronics, books, home, sport или свой" {...field('category')} />
        <Field label="Цена" inputMode="decimal" {...field('price')} />
        <Field label="Остаток" inputMode="numeric" {...field('stock')} />
      </div>
      <TextArea label="Описание" {...field('description')} />
      <ErrorNote error={error} />
      <div className="form-actions">
        <button type="submit" className="button primary" data-testid="save-product" disabled={busy}>Сохранить</button>
        <button type="button" className="button" onClick={onClose}>Закрыть</button>
        {error !== null && onReload && <button type="button" className="button" data-testid="reload-product" onClick={() => void onReload()}>Загрузить свежую версию</button>}
      </div>
    </form>
  )
}
