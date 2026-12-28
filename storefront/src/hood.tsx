import { useEffect, useState, useSyncExternalStore, type ReactNode } from 'react'
import { useLocation } from 'react-router'
import { journal, type RequestRecord } from './lib/journal'
import { orderQueries } from './lib/queries'

interface Consoles {
  kafkaConsole: string
  rabbitConsole: string
}

const tabs = { requests: 'Запросы', events: 'События', order: 'Заказ' }
type Tab = keyof typeof tabs

const time = new Intl.DateTimeFormat('ru', { hour: '2-digit', minute: '2-digit', second: '2-digit' })

/** Панель «Под капотом»: что стоит за действиями в магазине и где это проверить. */
export function Hood({ onClose }: { onClose: () => void }) {
  const { requests, events } = useSyncExternalStore(journal.subscribe, journal.get)
  const [tab, setTab] = useState<Tab>('requests')
  return (
    <aside className="hood" aria-label="Под капотом" data-testid="hood">
      <div className="hood-head">
        <h2>Под капотом</h2>
        <button type="button" className="button small" data-testid="hood-close" onClick={onClose}>Скрыть</button>
      </div>
      <div className="tabs" role="group" aria-label="Что показать">
        {Object.entries(tabs).map(([id, title]) => (
          <button key={id} type="button" aria-pressed={tab === id} data-testid={`hood-tab-${id}`} onClick={() => setTab(id as Tab)}>{title}</button>
        ))}
      </div>
      <div className="hood-body">
        {tab === 'requests' && (
          <>
            {requests.length === 0 && <p className="soft">Запросов пока не было.</p>}
            <ul data-testid="hood-request-list">{requests.map(r => <Request key={r.key} record={r} />)}</ul>
          </>
        )}
        {tab === 'events' && (
          <>
            {events.length === 0 && <p className="soft">Событий пока не было. Откройте страницу заказа: на ней работают поток статусов и чат.</p>}
            <ul data-testid="hood-event-list">
              {events.map(e => (
                <li key={e.key} className="record" data-testid="hood-event" data-channel={e.channel}>
                  <p className="record-line"><span className="record-kind">{e.channel}</span><span>{{ in: '← ', out: '→ ', state: '' }[e.direction]}{e.title}</span><time>{time.format(e.at)}</time></p>
                  {e.body && <pre>{e.body}</pre>}
                </li>
              ))}
            </ul>
          </>
        )}
        {tab === 'order' && <OrderHints requests={requests} />}
      </div>
      {tab !== 'order' && <button type="button" className="link hood-clear" data-testid="hood-clear" onClick={journal.clear}>Очистить</button>}
    </aside>
  )
}

function Request({ record: r }: { record: RequestRecord }) {
  const failed = r.status === 0 || (r.status ?? 0) >= 400
  return (
    <li className="record" data-testid="hood-request" data-correlation-id={r.correlationId}>
      <details>
        <summary className="record-line">
          <span className="record-kind">{r.method}</span>
          <span className="record-path">{r.path}{r.background && <span className="soft"> фоновая проверка</span>}</span>
          <span className={failed ? 'record-bad' : 'record-good'}>{r.status === null ? '…' : r.status || 'нет ответа'}</span>
          <time>{r.ms === undefined ? '' : `${r.ms} мс`}</time>
        </summary>
        <Copyable label="Correlation id" text={r.correlationId} />
        {Object.entries(r.headers).map(([name, value]) => <Copyable key={name} label={name} text={value} />)}
        {r.requestBody && <><h3>Запрос</h3><pre>{r.requestBody}</pre></>}
        {r.responseBody && <><h3>Ответ</h3><pre data-testid="hood-response">{r.responseBody}</pre></>}
        <Copyable label="Найти в логах" text={logsBy(r.correlationId)} />
        <p className="soft">Отправлен в {time.format(r.at)}</p>
      </details>
    </li>
  )
}

const logsBy = (text: string) => `docker compose logs shop delivery | grep -w "${text}"`

function OrderHints({ requests }: { requests: readonly RequestRecord[] }) {
  const { pathname } = useLocation()
  const id = /^\/(?:support\/)?orders\/(\d+)$/.exec(pathname)?.[1]
  const [consoles, setConsoles] = useState<Consoles | null>(null)
  useEffect(() => {
    fetch('/config.json').then(r => r.json()).then(setConsoles, () => {})
  }, [])

  if (!id) return <p className="soft" data-testid="hood-no-order">Откройте страницу заказа: здесь появятся готовые запросы к базе, ссылки на консоли и команды для логов.</p>
  const last = requests.find(r => r.method !== 'GET' && r.path.startsWith(`/api/v1/orders/${id}`))
  return (
    <div className="stack" data-testid="hood-order">
      <Hint title="Логи заказа">
        <Copyable text={logsBy(`order=${id}`)} testId="hood-logs" />
        {last && <><p className="soft">Последнее действие, {last.method} {last.path}:</p><Copyable text={logsBy(last.correlationId)} /></>}
      </Hint>
      <Hint title="Kafka">
        <p>Ключ сообщений — <code>{id}</code>. Номер действия — в заголовке <code>x-correlation-id</code>.</p>
        {consoles && <Links to={[['shop.orders', `${consoles.kafkaConsole}/topics/shop.orders`], ['delivery.events', `${consoles.kafkaConsole}/topics/delivery.events`]]} />}
      </Hint>
      <Hint title="RabbitMQ">
        <p>Логин и пароль <code>qa</code>. Обработанные сообщения из очередей исчезают, а <code>courier.tasks</code> ждёт вас.</p>
        {consoles && (
          <Links to={[
            ['courier.tasks', `${consoles.rabbitConsole}/#/queues/%2F/courier.tasks`],
            ['обменник courier', `${consoles.rabbitConsole}/#/exchanges/%2F/courier`],
            ['обменник notifications', `${consoles.rabbitConsole}/#/exchanges/%2F/notifications`],
            ['notifications.dlq', `${consoles.rabbitConsole}/#/queues/%2F/notifications.dlq`],
          ]} />
        )}
      </Hint>
      <Hint title="PostgreSQL">
        <Copyable text="docker compose exec postgres psql -U shop -d shop" />
        {orderQueries(id).map(q => <Copyable key={q.title} label={q.title} text={q.sql} testId="hood-sql" />)}
      </Hint>
    </div>
  )
}

function Hint({ title, children }: { title: string; children: ReactNode }) {
  return <section className="hint-block"><h3>{title}</h3>{children}</section>
}

function Links({ to }: { to: [string, string][] }) {
  return <p className="hood-links">{to.map(([title, url]) => <a key={url} href={url} target="_blank" rel="noreferrer">{title}</a>)}</p>
}

function Copyable({ label, text, testId }: { label?: string; text: string; testId?: string }) {
  const [copied, setCopied] = useState(false)
  const copy = () => {
    void navigator.clipboard.writeText(text).then(() => {
      setCopied(true)
      setTimeout(() => setCopied(false), 1500)
    })
  }
  return (
    <div className="copyable">
      {label && <span className="soft">{label}</span>}
      <code data-testid={testId}>{text}</code>
      <button type="button" className="link" aria-label={`Копировать: ${label ?? text}`} onClick={copy}>{copied ? 'Готово' : 'Копировать'}</button>
    </div>
  )
}
