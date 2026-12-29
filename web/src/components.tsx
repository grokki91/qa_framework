import { useState, type ReactNode } from 'react'
import Markdown from 'react-markdown'
import type { Links, Section } from './api'
import { useStand } from './hooks'

export function Text({ children }: { children: string }) {
  return <div className="prose"><Markdown>{children}</Markdown></div>
}

/** Ссылка на инструмент стенда. Пока адреса не загружены, показывает обычный текст. */
export function ToolLink({ to, path = '', children }: { to: keyof Links; path?: string; children?: ReactNode }) {
  const url = useStand().data?.links[to]
  if (!url) return <>{children}</>
  return <a href={url + path} target="_blank" rel="noreferrer">{children ?? url + path}</a>
}

export const sections: { id: Section; title: string }[] = [
  { id: 'REST', title: 'REST API' },
  { id: 'MESSAGING', title: 'Kafka и RabbitMQ' },
  { id: 'PROTOCOLS', title: 'SOAP, gRPC и GraphQL' },
  { id: 'REALTIME', title: 'WebSocket, SSE и сквозные сценарии' },
  { id: 'RESILIENCE', title: 'Нагрузка, хаос и контракты' },
  { id: 'SECURITY', title: 'Безопасность' },
  { id: 'DATABASE', title: 'База и миграции' },
  { id: 'OBSERVABILITY', title: 'Логи, метрики и трассировка' },
  { id: 'FLAKY', title: 'Нестабильные тесты' },
  { id: 'MOBILE', title: 'Android' },
]

/** Разделы, где дефекты спрятаны на стенде. В «Нестабильных тестах» чинят сами тесты. */
export const standSections = sections.filter(s => s.id !== 'FLAKY')

export function InlineText({ children }: { children: string }) {
  return <Markdown components={{ p: ({ children }) => <>{children}</> }}>{children}</Markdown>
}

export function ErrorNote({ children }: { children: ReactNode }) {
  return children ? <p className="note note-bad" role="alert">{children}</p> : null
}

export function Command({ children }: { children: string }) {
  const [copied, setCopied] = useState(false)
  const copy = async () => {
    await navigator.clipboard.writeText(children)
    setCopied(true)
    setTimeout(() => setCopied(false), 1500)
  }
  return (
    <div className="command">
      <pre><code>{children}</code></pre>
      <button type="button" className="button small" onClick={copy}>{copied ? 'Скопировано' : 'Копировать'}</button>
    </div>
  )
}

export function PageTitle({ title, children }: { title: string; children?: ReactNode }) {
  return (
    <header className="page-title">
      <h1>{title}</h1>
      {children && <p>{children}</p>}
    </header>
  )
}

const forms = new Intl.PluralRules('ru')

/** plural(3, 'дефект', 'дефекта', 'дефектов') → «3 дефекта» */
export function plural(n: number, one: string, few: string, many: string): string {
  const form = forms.select(n)
  return `${n} ${form === 'one' ? one : form === 'few' ? few : many}`
}

const dateFormat = new Intl.DateTimeFormat('ru', { day: 'numeric', month: 'long', hour: '2-digit', minute: '2-digit' })
export const formatDate = (iso: string) => dateFormat.format(new Date(iso))
