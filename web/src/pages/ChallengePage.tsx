import { useState, type FormEvent } from 'react'
import { Link, useParams } from 'react-router'
import { api, type Challenge, type CheckType } from '../api'
import { Command, ErrorNote, InlineText, Text, ToolLink } from '../components'
import { useAction, useLoad, useStand } from '../hooks'
import { checkLabels, levels, statusLabels } from './ChallengesPage'

const howChecked: Record<CheckType, string> = {
  EVIDENCE: 'Ничего вводить не нужно. Как только стенд заметит нужное событие, задание засчитается.',
  FLAG: 'Найдите в системе флаг вида QA{...} и введите его сюда.',
  ANSWER: 'Введите найденное значение.',
  AUTOTEST: 'Запустите проверку своих тестов командой из папки проекта с тестами. Результат появится здесь.',
}

export function ChallengePage() {
  const { id = '' } = useParams()
  const { data, error, set, reload } = useLoad(() => api.challenge(id), id, 1500)
  const stand = useStand()
  const action = useAction()

  if (!data) return <ErrorNote>{error}</ErrorNote>
  const { summary: c } = data
  const update = (request: () => Promise<Challenge>) => action.run(async () => {
    set(await request())
    await stand.reload()
  })
  const nextHintPrice = data.hints.length < 3 ? c.points / 5 : 0

  return (
    <article>
      <p className="crumbs"><Link to="/">Задания</Link></p>
      <header className="page-title">
        <h1>{c.title}</h1>
        <p>{levels[c.level]}, {c.points} баллов, {checkLabels[c.checkType]}</p>
      </header>

      {c.status === 'SOLVED' && (
        <p className="note note-good" role="status">
          <b>Решено.</b> Получено {c.score} из {c.points} баллов. Ниже открыт разбор.
        </p>
      )}

      <div className="columns">
        <div>
          <section><h2>Что случилось</h2><Text>{data.story}</Text></section>
          <section><h2>Что нужно сделать</h2><Text>{data.goal}</Text></section>
          <section>
            <h2>Проверка</h2>
            <p>{howChecked[c.checkType]}</p>
            {(c.checkType === 'FLAG' || c.checkType === 'ANSWER') && <AnswerForm id={c.id} onSolved={reload} />}
            {c.section === 'FLAKY' && <p>Тест лежит в папке <code>flaky</code>, команду запускайте оттуда.</p>}
            {c.checkType === 'AUTOTEST' && (
              <Command>{`java ../tools/TestLab.java --challenge ${c.id} -- ${data.command ?? './gradlew test'}`}</Command>
            )}
          </section>
          {data.breakdown && (
            <section className="breakdown">
              <h2>Разбор</h2>
              <Text>{data.breakdown.solution}</Text>
              {data.breakdown.faults.map(f => (
                <p key={f.id} className="muted">
                  Дефект <code>{f.id}</code> нарушает требование <Link to={`/spec#${f.requirement}`}>{f.requirement}</Link>.
                  В коде его видно по вызовам <code>lab.isFaultOn(...)</code>: рядом стоит и исправный вариант.
                </p>
              ))}
            </section>
          )}
        </div>

        <aside className="panel">
          <section>
            <h2>Стенд</h2>
            <p className={`status ${c.status.toLowerCase()}`}>{statusLabels[c.status]}</p>
            {c.active
              ? <p>Дефект включён, можно работать.</p>
              : <p>Запуск включит дефект и вернёт начальные данные. Созданные пользователи и заказы удалятся.</p>}
            <button type="button" className="button primary" disabled={action.busy} onClick={() => update(() => api.startChallenge(c.id))}>
              {c.active ? 'Запустить заново' : 'Запустить задание'}
            </button>
            <p className="links">
              <ToolLink to="shop" path="/swagger-ui.html">Swagger магазина</ToolLink>
              {c.section === 'MESSAGING' && (
                <>
                  <ToolLink to="delivery" path="/swagger-ui.html">Swagger доставки</ToolLink>
                  <ToolLink to="kafkaConsole">Консоль Kafka</ToolLink>
                  <ToolLink to="rabbitConsole">Консоль RabbitMQ</ToolLink>
                </>
              )}
              {c.section === 'RESILIENCE' && (
                <>
                  <ToolLink to="delivery" path="/swagger-ui.html">Swagger доставки</ToolLink>
                  <ToolLink to="kafkaConsole">Консоль Kafka</ToolLink>
                </>
              )}
              {c.section === 'OBSERVABILITY' && (
                <>
                  <ToolLink to="shop" path="/actuator/prometheus">Метрики магазина</ToolLink>
                  <ToolLink to="shop" path="/actuator/logfile">Лог магазина</ToolLink>
                  <ToolLink to="delivery" path="/actuator/prometheus">Метрики доставки</ToolLink>
                  <ToolLink to="delivery" path="/actuator/logfile">Лог доставки</ToolLink>
                </>
              )}
              <Link to="/stand">Учётные записи и адреса</Link>
              <Link to="/spec">Спецификация</Link>
            </p>
          </section>
          <section>
            <h2>Подсказки</h2>
            {data.hints.length > 0 && (
              <ol className="hints">{data.hints.map(h => <li key={h}><InlineText>{h}</InlineText></li>)}</ol>
            )}
            {data.hints.length < data.hintsTotal && (
              <button type="button" className="button" disabled={action.busy} onClick={() => update(() => api.hint(c.id))}>
                {`Открыть подсказку ${data.hints.length + 1} из ${data.hintsTotal}`}
                {!data.breakdown && nextHintPrice > 0 && ` (−${nextHintPrice})`}
              </button>
            )}
            {!data.breakdown && (
              <button
                type="button" className="link-button" disabled={action.busy}
                onClick={() => confirm('Открыть разбор? За это задание баллов уже не будет.') && update(() => api.giveUp(c.id))}
              >
                Сдаться и открыть разбор
              </button>
            )}
          </section>
          <ErrorNote>{action.error ?? error}</ErrorNote>
        </aside>
      </div>
    </article>
  )
}

function AnswerForm({ id, onSolved }: { id: string; onSolved: () => Promise<void> }) {
  const [answer, setAnswer] = useState('')
  const [wrong, setWrong] = useState(false)
  const action = useAction()

  const submit = (e: FormEvent) => {
    e.preventDefault()
    void action.run(async () => {
      const { correct } = await api.answer(id, answer)
      setWrong(!correct)
      if (correct) await onSolved()
    })
  }

  return (
    <form className="answer" onSubmit={submit}>
      <label htmlFor="answer">Ваш ответ</label>
      <div>
        <input
          id="answer" value={answer} autoComplete="off" spellCheck={false}
          onChange={e => { setAnswer(e.target.value); setWrong(false) }}
        />
        <button className="button primary" disabled={action.busy || !answer.trim()}>Проверить ответ</button>
      </div>
      {wrong && <ErrorNote>Не подошло. Проверьте, что задание запущено и значение скопировано целиком.</ErrorNote>}
      <ErrorNote>{action.error}</ErrorNote>
    </form>
  )
}
