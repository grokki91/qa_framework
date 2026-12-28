import { NavLink, Link, Route, Routes } from 'react-router'
import { api } from './api'
import { ErrorNote } from './components'
import { StandContext, useAction, useLoad, useStand } from './hooks'
import { AutotestsPage } from './pages/AutotestsPage'
import { ChallengePage } from './pages/ChallengePage'
import { ChallengesPage } from './pages/ChallengesPage'
import { ExamPage } from './pages/ExamPage'
import { FaultsPage } from './pages/FaultsPage'
import { HuntPage } from './pages/HuntPage'
import { SpecPage } from './pages/SpecPage'
import { StandPage } from './pages/StandPage'

const pages = [
  { to: '/', label: 'Задания' },
  { to: '/hunt', label: 'Слепая охота' },
  { to: '/autotests', label: 'Мои автотесты' },
  { to: '/exam', label: 'Экзамен' },
  { to: '/faults', label: 'Дефекты' },
  { to: '/spec', label: 'Спецификация' },
  { to: '/stand', label: 'Стенд' },
]

export function App() {
  const stand = useLoad(api.stand, 'stand', 2000)
  return (
    <StandContext value={stand}>
      <div className="layout">
        <aside className="sidebar">
          <Link to="/" className="brand"><img src="/favicon.svg" alt="" width="28" height="28" />QA-полигон</Link>
          <nav aria-label="Разделы">
            {pages.map(s => <NavLink key={s.to} to={s.to} end={s.to === '/'}>{s.label}</NavLink>)}
            {stand.data && <a href={stand.data.links.storefront} target="_blank" rel="noreferrer" data-testid="open-storefront">Открыть магазин ↗</a>}
          </nav>
        </aside>
        <div className="content">
          <StandBar />
          <main>
            <Routes>
              <Route path="/" element={<ChallengesPage />} />
              <Route path="/challenges/:id" element={<ChallengePage />} />
              <Route path="/hunt" element={<HuntPage />} />
              <Route path="/autotests" element={<AutotestsPage />} />
              <Route path="/exam" element={<ExamPage />} />
              <Route path="/faults" element={<FaultsPage />} />
              <Route path="/spec" element={<SpecPage />} />
              <Route path="/stand" element={<StandPage />} />
              <Route path="*" element={<p>Такой страницы нет. <Link to="/">Открыть задания</Link></p>} />
            </Routes>
          </main>
        </div>
      </div>
    </StandContext>
  )
}

const modeLinks = { FREE: '/faults', HUNT: '/hunt', TEST_RUN: '/autotests', EXAM: '/exam' }

/** Главный вопрос на любой странице: стенд сейчас исправен или с дефектами? */
function StandBar() {
  const { data, error, set } = useStand()
  const action = useAction()
  if (error) return <div className="stand-bar bad" role="status"><b>Нет связи</b><span>{error}</span></div>
  if (!data) return <div className="stand-bar" role="status">Проверяем стенд…</div>
  if (data.unavailable.length > 0) {
    return (
      <div className="stand-bar bad" role="status">
        <b>Стенд не готов</b><span>Не отвечает: {data.unavailable.join(', ')}. Проверьте контейнеры.</span>
      </div>
    )
  }
  if (data.mode === 'CLEAN') {
    return <div className={`stand-bar ${data.brokenLinks.length > 0 ? 'warn' : 'good'}`} role="status"><b>Исправная версия</b><span>Стенд работает по спецификации.</span><BrokenLinks names={data.brokenLinks} /></div>
  }
  const link = data.mode === 'CHALLENGE' ? `/challenges/${data.ref}` : modeLinks[data.mode]
  return (
    <div className="stand-bar warn" role="status">
      <b>{data.mode === 'TEST_RUN' ? 'Стенд занят' : 'На стенде есть дефекты'}</b>
      <span><Link to={link}>{data.title}</Link></span>
      <BrokenLinks names={data.brokenLinks} />
      {/* Экзамен прерывают только на его странице: случайное нажатие здесь стоило бы попытки */}
      {data.mode !== 'EXAM' && <button type="button" className="button small" disabled={action.busy} onClick={() => action.run(async () => set(await api.clean()))}>
        {data.mode === 'TEST_RUN' ? 'Прервать прогон' : 'Вернуть исправную версию'}
      </button>}
      <ErrorNote>{action.error}</ErrorNote>
    </div>
  )
}

/** Забытый обрыв связи легко принять за дефект, поэтому о нём видно всегда. */
function BrokenLinks({ names }: { names: string[] }) {
  if (names.length === 0) return null
  return <span>Связь нарушена через Toxiproxy: {names.join(', ')}.</span>
}
