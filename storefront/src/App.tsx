import { useEffect, useState, type FormEvent, type ReactNode } from 'react'
import { Link, Navigate, NavLink, Route, Routes, useLocation, useNavigate, useSearchParams } from 'react-router'
import { Icon } from './art'
import { Hood } from './hood'
import { useStore } from './state'
import { Crash, Empty, Loading } from './ui'
import { AdminPage } from './pages/AdminPage'
import { CartPage } from './pages/CartPage'
import { CatalogPage } from './pages/CatalogPage'
import { CheckoutPage } from './pages/CheckoutPage'
import { CourierPage } from './pages/CourierPage'
import { LoginPage } from './pages/LoginPage'
import { NotificationsPage } from './pages/NotificationsPage'
import { OrderPage } from './pages/OrderPage'
import { OrdersPage } from './pages/OrdersPage'
import { ProductPage } from './pages/ProductPage'
import { ProfilePage } from './pages/ProfilePage'
import { SupportOrderPage, SupportPage } from './pages/SupportPage'

const HOOD = 'storefront.hood'

export function App() {
  const { epoch, notice, notify } = useStore()
  const [hood, setHood] = useState(() => localStorage.getItem(HOOD) === 'open')
  useEffect(() => { localStorage.setItem(HOOD, hood ? 'open' : 'closed') }, [hood])
  const { pathname } = useLocation()
  // Фигурные скобки нужны: в новых браузерах scrollTo возвращает Promise, а React ждёт функцию очистки
  useEffect(() => { void window.scrollTo(0, 0) }, [pathname])
  return (
    <div className={hood ? 'page with-hood' : 'page'}>
      <a className="skip" href="#main">К содержанию</a>
      <Header hood={hood} onHood={() => setHood(open => !open)} />
      <main id="main">
        {notice && (
          <div className="note info notice" role="status" data-testid="notice">
            <p>{notice}</p>
            <button type="button" className="button small" onClick={() => notify(null)}>Понятно</button>
          </div>
        )}
        {/* Новый ключ — новые экраны: после сброса стенда старых данных не остаётся */}
        <Crash key={`${epoch} ${pathname}`}>
          <Routes key={epoch}>
            <Route path="/" element={<CatalogPage />} />
            <Route path="/products/:id" element={<ProductPage />} />
            <Route path="/login" element={<LoginPage />} />
            <Route path="/cart" element={<SignedIn><CartPage /></SignedIn>} />
            <Route path="/checkout" element={<SignedIn><CheckoutPage /></SignedIn>} />
            <Route path="/orders" element={<SignedIn><OrdersPage /></SignedIn>} />
            <Route path="/orders/:id" element={<SignedIn><OrderPage /></SignedIn>} />
            <Route path="/notifications" element={<SignedIn><NotificationsPage /></SignedIn>} />
            <Route path="/profile" element={<SignedIn><ProfilePage /></SignedIn>} />
            <Route path="/support" element={<SignedIn><SupportPage /></SignedIn>} />
            <Route path="/support/orders/:id" element={<SignedIn><SupportOrderPage /></SignedIn>} />
            <Route path="/admin/:tab?" element={<SignedIn><AdminPage /></SignedIn>} />
            <Route path="/courier" element={<CourierPage />} />
            <Route path="*" element={<Empty title="Такой страницы нет"><Link className="button" to="/">Открыть каталог</Link></Empty>} />
          </Routes>
        </Crash>
      </main>
      <Footer />
      {hood && <Hood onClose={() => setHood(false)} />}
    </div>
  )
}

/** Пускает только вошедших. Роль не проверяет: права решает сервер, и его отказ должен быть виден. */
export function SignedIn({ children }: { children: ReactNode }) {
  const { user } = useStore()
  const { pathname, search } = useLocation()
  if (user === undefined) return <Loading label="Проверяем вход…" />
  if (user === null) return <Navigate to={`/login?next=${encodeURIComponent(pathname + search)}`} replace />
  return children
}

function Header({ hood, onHood }: { hood: boolean; onHood: () => void }) {
  const { user, cart } = useStore()
  const inCart = cart?.items.length ?? 0
  return (
    <header className="header">
      <div className="header-row">
        <Link to="/" className="brand" data-testid="nav-home"><img src="/favicon.svg" alt="" width="32" height="32" />Полигон</Link>
        <Search />
        <button type="button" className="hood-toggle" aria-pressed={hood} aria-label="Под капотом" title="Под капотом" data-testid="hood-toggle" onClick={onHood}><Icon name="hood" /></button>
        <nav className="nav" aria-label="Основное меню">
          <NavLink to="/" end className="only-phone"><Icon name="catalog" />Каталог</NavLink>
          <NavLink to="/cart" data-testid="nav-cart" aria-label={inCart > 0 ? `Корзина, позиций: ${inCart}` : 'Корзина'}>
            <Icon name="cart" />Корзина
            {inCart > 0 && <span className="badge" data-testid="cart-count">{inCart}</span>}
          </NavLink>
          <NavLink to="/orders" data-testid="nav-orders"><Icon name="orders" />Заказы</NavLink>
          {(user?.role === 'SUPPORT' || user?.role === 'ADMIN') && (
            <NavLink to={user.role === 'ADMIN' ? '/admin' : '/support'} data-testid="nav-work"><Icon name="work" />Работа</NavLink>
          )}
          {user?.role === 'CUSTOMER' && <NavLink to="/notifications" data-testid="nav-notifications"><Icon name="bell" />Письма</NavLink>}
          {user
            ? <NavLink to="/profile" data-testid="nav-profile"><Icon name="profile" /><span className="nav-name" data-testid="user-name">{user.name}</span></NavLink>
            : <NavLink to="/login" data-testid="nav-login"><Icon name="login" />Войти</NavLink>}
        </nav>
      </div>
    </header>
  )
}

function Search() {
  const navigate = useNavigate()
  const [params] = useSearchParams()
  const applied = params.get('q') ?? ''
  const [text, setText] = useState(applied)
  useEffect(() => setText(applied), [applied])
  const submit = (e: FormEvent) => {
    e.preventDefault()
    navigate(text ? `/?${new URLSearchParams({ q: text })}` : '/')
  }
  return (
    <form className="search" role="search" onSubmit={submit}>
      <input type="search" aria-label="Поиск товаров" placeholder="Найти товар" data-testid="search" value={text} onChange={e => setText(e.target.value)} />
      <button type="submit" aria-label="Найти" data-testid="search-submit"><Icon name="search" /></button>
    </form>
  )
}

function Footer() {
  return (
    <footer className="footer">
      <p>Учебный магазин QA-полигона. Товары и деньги ненастоящие, а запросы, события и сообщения — настоящие.</p>
      <nav aria-label="Рабочие места">
        <Link to="/support" data-testid="nav-support">Поддержка</Link>
        <Link to="/admin" data-testid="nav-admin">Администратор</Link>
        <Link to="/courier" data-testid="nav-courier">Курьер</Link>
      </nav>
    </footer>
  )
}
