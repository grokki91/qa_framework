import { useState } from 'react'
import { Link } from 'react-router'
import { api } from '../api'
import { ErrorNote, InlineText, PageTitle } from '../components'
import { useAction, useLoad, useStand } from '../hooks'

export function FaultsPage() {
  const [revealed, setRevealed] = useState(false)
  return (
    <>
      <PageTitle title="Дефекты">
        Включайте дефекты вручную и сравнивайте поведение исправной и сломанной версии. Так удобно отлаживать свои тесты.
      </PageTitle>
      {revealed ? <FaultList /> : (
        <section className="panel">
          <p><b>Здесь спойлеры.</b> Список раскрывает ответы ко всем заданиям и охоте. Лучше открыть его, когда задания уже решены.</p>
          <button type="button" className="button" onClick={() => setRevealed(true)}>Показать все дефекты</button>
        </section>
      )}
    </>
  )
}

function FaultList() {
  const faults = useLoad(api.faults, 'faults')
  const stand = useStand()
  const action = useAction()
  if (!faults.data || !stand.data) return <ErrorNote>{faults.error}</ErrorNote>

  const busyElsewhere = stand.data.faultIds === null
  const active = new Set(stand.data.faultIds ?? [])
  const toggle = (id: string) => action.run(async () => {
    const next = new Set(active)
    if (!next.delete(id)) next.add(id)
    stand.set(await api.selectFaults([...next]))
  })

  return (
    <>
      {busyElsewhere && (
        <p className="note">Сейчас идёт «{stand.data.title}». Верните исправную версию, чтобы управлять дефектами вручную.</p>
      )}
      <ErrorNote>{action.error}</ErrorNote>
      {Object.entries(Object.groupBy(faults.data, f => f.area)).map(([area, list]) => (
        <section key={area}>
          <h2>{area}</h2>
          <ul className="toggles">
            {list?.map(f => (
              <li key={f.id}>
                <label>
                  <input type="checkbox" role="switch" checked={active.has(f.id)} disabled={busyElsewhere || action.busy} onChange={() => toggle(f.id)} />
                  <span>
                    <b>{f.title}</b>
                    <span className="muted"><InlineText>{f.explanation}</InlineText></span>
                  </span>
                </label>
                <Link to={`/spec#${f.requirement}`}>{f.requirement}</Link>
              </li>
            ))}
          </ul>
        </section>
      ))}
    </>
  )
}
