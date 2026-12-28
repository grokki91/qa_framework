import { useEffect, useState } from 'react'
import { api, type Exam } from '../api'
import { Command, ErrorNote, InlineText, PageTitle, formatDate, plural } from '../components'
import { useAction, useLoad, useStand } from '../hooks'
import { Run } from './AutotestsPage'

export function ExamPage() {
  const { data, error, reload } = useLoad(api.exams, 'exams', 2000)
  if (!data) return <ErrorNote>{error}</ErrorNote>
  const active = data.find(e => e.status === 'HUNTING' || e.status === 'TESTING')
  return (
    <>
      <PageTitle title="Экзамен">
        Две части, два часа, никаких подсказок. Какие ответы верны, видно только в конце.
      </PageTitle>
      {active ? <ActiveExam key={active.status} exam={active} onChange={reload} /> : <StartExam onStart={reload} />}
      <History exams={data.filter(e => e !== active)} />
    </>
  )
}

function StartExam({ onStart }: { onStart: () => Promise<void> }) {
  const stand = useStand()
  const action = useAction()
  const start = () => action.run(async () => {
    await api.startExam()
    await Promise.all([onStart(), stand.reload()])
  })
  return (
    <section className="panel">
      <h2>Как проходит</h2>
      <ol className="steps">
        <li><b>Охота, 50 баллов.</b> На стенде спрятаны 5 дефектов, каждый из своего раздела. Какие разделы попадутся, неизвестно, но не Android. Верное требование — 10 баллов, ошибочное — минус 5.</li>
        <li><b>Автотесты, 50 баллов.</b> Ваши тесты запускаются на 10 случайных дефектах. Каждый пойманный — 5 баллов.</li>
      </ol>
      <p>Для сдачи нужно 70 баллов. Тесты лучше подготовить заранее: время у частей общее.</p>
      <p className="muted">Данные стенда вернутся к начальным. Другое занятие прервёт экзамен.</p>
      <button type="button" className="button primary" disabled={action.busy} onClick={start}>Начать экзамен</button>
      <ErrorNote>{action.error}</ErrorNote>
    </section>
  )
}

function ActiveExam({ exam, onChange }: { exam: Exam; onChange: () => Promise<void> }) {
  const stand = useStand()
  const action = useAction()
  const run = (request: () => Promise<unknown>) => action.run(async () => {
    await request()
    await Promise.all([onChange(), stand.reload()])
  })
  return (
    <section>
      <div className="score">
        <p><b>{exam.status === 'HUNTING' ? 1 : 2}</b> часть из 2</p>
        <Countdown until={exam.expiresAt} />
      </div>
      {exam.status === 'HUNTING' ? <Hunting exam={exam} busy={action.busy} run={run} /> : <Testing exam={exam} busy={action.busy} run={run} />}
      <ErrorNote>{action.error}</ErrorNote>
    </section>
  )
}

interface PartProps { exam: Exam; busy: boolean; run: (request: () => Promise<unknown>) => Promise<void> }

function Hunting({ exam, busy, run }: PartProps) {
  const requirements = useLoad(api.requirements, 'requirements')
  return (
    <>
      <h2>Какие требования нарушены?</h2>
      <p className="muted">Спрятано {plural(exam.hidden, 'дефект', 'дефекта', 'дефектов')}. Отметьте нарушенные требования. Отметку можно снять, пока часть не сдана.</p>
      {requirements.data?.filter(area => area.section !== 'MOBILE').map(area => {
        const marked = area.items.filter(r => exam.reports.includes(r.id)).length
        return (
          <details key={area.area} className="area">
            <summary>{area.area}{marked > 0 && ` (отмечено: ${marked})`}</summary>
            {area.items.map(r => (
              <label key={r.id} className="requirement-choice">
                <input
                  type="checkbox" checked={exam.reports.includes(r.id)} disabled={busy}
                  onChange={e => { const violated = e.target.checked; void run(() => api.examReport(exam.id, r.id, violated)) }}
                />
                <span><code>{r.id}</code> <InlineText>{r.text}</InlineText></span>
              </label>
            ))}
          </details>
        )
      })}
      <ErrorNote>{requirements.error}</ErrorNote>
      <p>Отмечено: {exam.reports.length === 0 ? 'пока ничего' : exam.reports.join(', ')}</p>
      <div className="actions">
        <button
          type="button" className="button primary" disabled={busy}
          onClick={() => confirm('Сдать первую часть? Вернуться к ней будет нельзя.') && run(() => api.finishExamHunt(exam.id))}
        >
          Сдать и перейти к автотестам
        </button>
        <FinishButton exam={exam} busy={busy} run={run} />
      </div>
    </>
  )
}

function Testing({ exam, busy, run }: PartProps) {
  const runs = useLoad(api.testRuns, 'test-runs', 1500)
  const current = runs.data?.find(r => r.examId === exam.id)
  return (
    <>
      <h2>Запустите свои автотесты</h2>
      <p>Откройте папку с тестами и передайте команду запуска после двойного дефиса:</p>
      <Command>java ../tools/TestLab.java --exam -- ./gradlew test</Command>
      <p className="muted">
        Стенд сейчас исправен. Если тесты упадут на исправной версии или вы прервёте прогон, его можно начать заново, но дефекты будут другими.
        Прогон, начатый вовремя, засчитается целиком.
      </p>
      {current && <Run run={current} open />}
      <FinishButton exam={exam} busy={busy} run={run} />
    </>
  )
}

function FinishButton({ exam, busy, run }: PartProps) {
  return (
    <button
      type="button" className="link-button" disabled={busy}
      onClick={() => confirm('Завершить экзамен сейчас? За несделанное баллов не будет.') && run(() => api.finishExam(exam.id))}
    >
      Завершить экзамен
    </button>
  )
}

function Countdown({ until }: { until: string }) {
  const [now, setNow] = useState(Date.now)
  useEffect(() => {
    const timer = setInterval(() => setNow(Date.now()), 1000)
    return () => clearInterval(timer)
  }, [])
  const left = Math.max(0, Math.floor((new Date(until).getTime() - now) / 1000))
  const part = (n: number) => String(n).padStart(2, '0')
  return <p><b role="timer">{Math.floor(left / 3600)}:{part(Math.floor(left / 60) % 60)}:{part(left % 60)}</b> осталось</p>
}

function History({ exams }: { exams: Exam[] }) {
  if (exams.length === 0) return null
  return (
    <section>
      <h2>Прошлые попытки</h2>
      {exams.map((e, i) => (
        <details key={e.id} className="area" open={i === 0}>
          <summary>{formatDate(e.startedAt)}: {e.result ? `${e.result.passed ? 'сдан' : 'не сдан'}, ${e.result.score} из 100` : 'прерван'}</summary>
          {e.result ? <Result result={e.result} /> : <p className="muted">Экзамен прервало другое занятие. Результата нет.</p>}
        </details>
      ))}
    </section>
  )
}

function Result({ result }: { result: NonNullable<Exam['result']> }) {
  return (
    <div>
      <p className={`note ${result.passed ? 'note-good' : 'note-bad'}`}>
        <b>{result.passed ? 'Экзамен сдан.' : 'Экзамен не сдан.'}</b> Охота: {result.huntScore} из 50. Автотесты: {result.testScore} из 50.
      </p>
      <h3>Охота</h3>
      <ul className="findings">
        {result.faults.map(({ fault, found }) => (
          <li key={fault.id}>
            <b className={found ? 'good-text' : 'bad-text'}>{found ? 'Найден' : 'Пропущен'}</b>
            <span><b>{fault.title}</b> (<code>{fault.requirement}</code>). <InlineText>{fault.explanation}</InlineText></span>
          </li>
        ))}
        {result.falseReports.map(id => (
          <li key={id}><b className="bad-text">Мимо</b><span><code>{id}</code>: это требование не нарушено</span></li>
        ))}
      </ul>
      <h3>Автотесты</h3>
      {result.testRun ? <Run run={result.testRun} open /> : <p className="muted">До этой части дело не дошло.</p>}
    </div>
  )
}
