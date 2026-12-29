import { api, type TestRun } from '../api'
import { Command, ErrorNote, PageTitle, formatDate } from '../components'
import { useLoad } from '../hooks'

export function AutotestsPage() {
  const { data, error } = useLoad(api.testRuns, 'test-runs', 1500)
  return (
    <>
      <PageTitle title="Мои автотесты">
        Проверьте не стенд, а свои тесты. Хороший набор зелёный на исправной версии и краснеет на каждой сломанной.
      </PageTitle>
      <section>
        <h2>Как запустить</h2>
        <p>Откройте папку с тестами и передайте команду запуска после двойного дефиса. Пример для стартового проекта <code>autotests</code>:</p>
        <Command>java ../tools/TestLab.java -- ./gradlew test</Command>
        <p>Подойдёт любой инструмент, который при упавшем тесте завершается с ненулевым кодом: pytest, Playwright, Newman, k6.</p>
        <Command>java ../tools/TestLab.java -- pytest</Command>
        <p>Чтобы проверить только один раздел, добавьте <code>--section rest</code>, <code>--section messaging</code>, <code>--section protocols</code>, <code>--section realtime</code>, <code>--section resilience</code>, <code>--section security</code>, <code>--section database</code>, <code>--section observability</code> или <code>--section mobile</code>. Дефекты приложения проверяются только отдельно, из папки <code>android</code>:</p>
        <Command>java ../tools/TestLab.java --section mobile -- ./gradlew connectedDebugAndroidTest</Command>
        <p className="muted">Нужна Java 17 или новее. Пока идёт прогон, стендом управляет тренажёр, а данные сбрасываются перед каждым вариантом.</p>
      </section>
      <ErrorNote>{error}</ErrorNote>
      <section>
        <h2>Прогоны</h2>
        {data?.length === 0 && <p className="muted">Прогонов ещё не было. Первый появится здесь сразу после запуска команды.</p>}
        {data?.map((run, i) => <Run key={run.id} run={run} open={i === 0} />)}
      </section>
    </>
  )
}

export function Run({ run, open }: { run: TestRun; open: boolean }) {
  const current = run.status === 'RUNNING' ? run.variants.findIndex(v => v.testsFailed === null) : -1
  const cell = (v: TestRun['variants'][number], i: number) => {
    if (v.testsFailed === null) return i === current ? 'current' : 'pending'
    return v.testsFailed !== v.baseline ? 'good' : 'bad'
  }
  const survivors = Object.entries(Object.groupBy(run.variants.filter(v => !v.baseline && v.testsFailed === false), v => v.area ?? ''))
  const caught = run.variants.flatMap(v => (v.fault ? [v.fault] : []))

  return (
    <details className="area" open={open}>
      <summary>{formatDate(run.startedAt)}: {run.message}{run.challengeId && ' (задание)'}{run.examId && ' (экзамен)'}</summary>
      <div className="variants">
        {run.variants.map((v, i) => (
          <span key={i} className={cell(v, i)} title={v.label + (v.seconds === null ? '' : `, ${v.seconds} с`)}>
            {v.baseline ? 'исправная' : i}
          </span>
        ))}
      </div>
      {caught.length > 0 && (
        <>
          <h3>Пойманы</h3>
          <ul className="findings">
            {caught.map(f => <li key={f.id}><code>{f.requirement}</code><span>{f.title}</span></li>)}
          </ul>
        </>
      )}
      {survivors.length > 0 && (
        <>
          <h3>Выжили</h3>
          <p className="muted">Тесты остались зелёными, хотя в этих областях был дефект:</p>
          <ul className="findings">
            {survivors.map(([area, list]) => <li key={area}><b>{list?.length}</b><span>{area}</span></li>)}
          </ul>
        </>
      )}
    </details>
  )
}
