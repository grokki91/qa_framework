import { useState } from 'react'
import { api, type Hunt, type Section } from '../api'
import { ErrorNote, InlineText, PageTitle, formatDate, plural, standSections } from '../components'
import { useAction, useLoad, useStand } from '../hooks'

export function HuntPage() {
  const { data, error, reload } = useLoad(api.hunts, 'hunts')
  if (!data) return <ErrorNote>{error}</ErrorNote>
  const active = data.find(h => h.status === 'ACTIVE')
  return (
    <>
      <PageTitle title="Слепая охота">
        Тренажёр прячет на стенде случайные дефекты и не говорит какие. Найдите расхождения со спецификацией и назовите нарушенные требования.
      </PageTitle>
      {active ? <ActiveHunt hunt={active} onChange={reload} /> : <StartHunt onStart={reload} />}
      <History hunts={data.filter(h => h.status !== 'ACTIVE')} />
    </>
  )
}

function StartHunt({ onStart }: { onStart: () => Promise<void> }) {
  const [count, setCount] = useState(3)
  const [section, setSection] = useState<Section | null>(null)
  const stand = useStand()
  const action = useAction()
  const start = () => action.run(async () => {
    await api.startHunt(count, section)
    await Promise.all([onStart(), stand.reload()])
  })
  return (
    <section className="panel">
      <fieldset className="choice">
        <legend>Сколько дефектов спрятать</legend>
        {[1, 2, 3, 4, 5].map(n => (
          <label key={n}><input type="radio" name="count" checked={count === n} onChange={() => setCount(n)} /><span>{n}</span></label>
        ))}
      </fieldset>
      <fieldset className="choice">
        <legend>Где искать</legend>
        {[{ id: null, title: 'Везде, кроме Android' }, ...standSections].map(s => (
          <label key={s.title}><input type="radio" name="section" checked={section === s.id} onChange={() => setSection(s.id)} /><span>{s.title}</span></label>
        ))}
      </fieldset>
      <p className="muted">Данные стенда вернутся к начальным, текущее задание остановится.</p>
      <button type="button" className="button primary" disabled={action.busy} onClick={start}>Начать охоту</button>
      <ErrorNote>{action.error}</ErrorNote>
    </section>
  )
}

function ActiveHunt({ hunt, onChange }: { hunt: Hunt; onChange: () => Promise<void> }) {
  const requirements = useLoad(api.requirements, 'requirements')
  const stand = useStand()
  const [selected, setSelected] = useState('')
  const action = useAction()
  const reported = new Map(hunt.reports.map(r => [r.requirementId, r.correct]))

  const run = (request: () => Promise<unknown>) => action.run(async () => {
    await request()
    setSelected('')
    await Promise.all([onChange(), stand.reload()])
  })

  return (
    <section>
      <div className="score">
        <p><b>{hunt.found}</b> из {hunt.total} найдено</p>
        <p><b>{hunt.falseReports}</b> мимо</p>
      </div>
      <h2>Какое требование нарушено?</h2>
      <p className="muted">Выберите требование, когда воспроизвели расхождение. Промахи тоже считаются.</p>
      {requirements.data?.map(area => (
        <details key={area.area} className="area">
          <summary>{area.area}</summary>
          {area.items.map(r => {
            const result = reported.get(r.id)
            return (
              <label key={r.id} className="requirement-choice">
                <input
                  type="radio" name="requirement" value={r.id} disabled={result !== undefined}
                  checked={selected === r.id} onChange={() => setSelected(r.id)}
                />
                <span>
                  <code>{r.id}</code> <InlineText>{r.text}</InlineText>
                  {result !== undefined && <b className={result ? 'good-text' : 'bad-text'}>{result ? ' Верно, здесь дефект' : ' Здесь всё в порядке'}</b>}
                </span>
              </label>
            )
          })}
        </details>
      ))}
      <ErrorNote>{action.error ?? requirements.error}</ErrorNote>
      <div className="actions">
        <button type="button" className="button primary" disabled={!selected || action.busy} onClick={() => run(() => api.report(hunt.id, selected))}>
          {selected ? `Сообщить о нарушении ${selected}` : 'Сообщить о нарушении'}
        </button>
        <button
          type="button" className="link-button" disabled={action.busy}
          onClick={() => confirm('Завершить охоту и показать все спрятанные дефекты?') && run(() => api.finishHunt(hunt.id))}
        >
          Закончить и показать ответы
        </button>
      </div>
    </section>
  )
}

function History({ hunts }: { hunts: Hunt[] }) {
  if (hunts.length === 0) return null
  return (
    <section>
      <h2>Прошлые охоты</h2>
      {hunts.map((h, i) => (
        <details key={h.id} className="area" open={i === 0}>
          <summary>
            {formatDate(h.startedAt)}: найдено {h.found} из {h.total}
            {h.falseReports > 0 && `, мимо ${plural(h.falseReports, 'раз', 'раза', 'раз')}`}
            {h.status === 'ABANDONED' && ', прервана'}
          </summary>
          <ul className="findings">
            {h.faults?.map(({ fault, found }) => (
              <li key={fault.id}>
                <b className={found ? 'good-text' : 'bad-text'}>{found ? 'Найден' : 'Пропущен'}</b>
                <span><b>{fault.title}</b> (<code>{fault.requirement}</code>). <InlineText>{fault.explanation}</InlineText></span>
              </li>
            ))}
          </ul>
        </details>
      ))}
    </section>
  )
}
