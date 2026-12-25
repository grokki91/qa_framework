import { Link } from 'react-router'
import { api, type ChallengeStatus, type ChallengeSummary, type CheckType } from '../api'
import { ErrorNote, PageTitle, sections } from '../components'
import { useAction, useLoad } from '../hooks'

export const levels = ['', 'Новичок', 'Уверенный', 'Продвинутый', 'Эксперт']

export const checkLabels: Record<CheckType, string> = {
  EVIDENCE: 'засчитывается само',
  FLAG: 'найти флаг',
  ANSWER: 'дать ответ',
  AUTOTEST: 'написать автотест',
}

export const statusLabels: Record<ChallengeStatus, string> = {
  NEW: 'Не начато',
  IN_PROGRESS: 'В работе',
  SOLVED: 'Решено',
  GAVE_UP: 'Разбор открыт',
}

export function ChallengesPage() {
  const { data, error, reload } = useLoad(api.challenges, 'challenges', 3000)
  const reset = useAction()

  if (!data) return <ErrorNote>{error}</ErrorNote>
  const solved = data.filter(c => c.status === 'SOLVED').length
  const score = data.reduce((sum, c) => sum + c.score, 0)
  const total = data.reduce((sum, c) => sum + c.points, 0)

  const resetProgress = () => {
    if (confirm('Стереть решения, подсказки и баллы по всем заданиям?')) {
      void reset.run(async () => { await api.resetProgress(); await reload() })
    }
  }

  return (
    <>
      <PageTitle title="Задания">
        Каждое задание ломает стенд по-своему. Работайте любыми инструментами или своим кодом, а тренажёр проверит результат.
      </PageTitle>
      <div className="progress">
        <div className="progress-track" role="img" aria-label={`Решено ${solved} из ${data.length}`}>
          {data.map(c => <i key={c.id} className={c.status.toLowerCase()} />)}
        </div>
        <p><b>{solved}</b> из {data.length} решено, <b>{score}</b> из {total} баллов</p>
        {data.some(c => c.status !== 'NEW') && (
          <button type="button" className="link-button" disabled={reset.busy} onClick={resetProgress}>Сбросить прогресс</button>
        )}
      </div>
      <ErrorNote>{reset.error}</ErrorNote>
      {sections.map(section => (
        <section key={section.id}>
          <h2>{section.title}</h2>
          <ul className="rows">
            {data.filter(c => c.section === section.id).map(c => <ChallengeRow key={c.id} challenge={c} />)}
          </ul>
        </section>
      ))}
    </>
  )
}

function ChallengeRow({ challenge: c }: { challenge: ChallengeSummary }) {
  return (
    <li>
      <Link to={`/challenges/${c.id}`} className="row">
        <span className="row-main">
          <span className="row-title">{c.title}</span>
          <span className="muted">{c.summary}</span>
          <span className="tags">{c.tags.map(t => <span key={t}>{t}</span>)}</span>
        </span>
        <span className="row-side">
          <span className={`status ${c.status.toLowerCase()}`}>{c.active && c.status !== 'SOLVED' ? 'Идёт сейчас' : statusLabels[c.status]}</span>
          <span className="muted">{c.status === 'SOLVED' ? `${c.score} из ${c.points}` : `${c.points} баллов`}</span>
          <span className="muted">{levels[c.level]}, {checkLabels[c.checkType]}</span>
        </span>
      </Link>
    </li>
  )
}
