import { useState, type ReactNode } from 'react'
import Markdown from 'react-markdown'
import { useStand } from './hooks'

/** Подставляет настоящий адрес магазина: порт мог измениться в .env. */
export function Text({ children }: { children: string }) {
  const shopUrl = useStand().data?.shopUrl ?? 'http://localhost:8080'
  return (
    <div className="prose">
      <Markdown>{children.replaceAll('{{shop}}', shopUrl)}</Markdown>
    </div>
  )
}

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
