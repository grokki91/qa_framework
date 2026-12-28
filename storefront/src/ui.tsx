import { Component, useId, type InputHTMLAttributes, type ReactNode, type TextareaHTMLAttributes } from 'react'
import { ApiError } from './lib/http'

/** Ошибка вместе с кодом: по нему её ищут в спецификации и в логах. */
export function ErrorNote({ error, onRetry }: { error: unknown; onRetry?: () => void }) {
  if (!error) return null
  const known = error instanceof ApiError ? error : null
  return (
    <div className="note bad" role="alert" data-testid="error" data-code={known?.code}>
      <p>{error instanceof Error ? error.message : 'Что-то пошло не так.'}</p>
      {known && known.fields.length > 0 && (
        <ul>{known.fields.map((f, i) => <li key={i}>{f.field}: {f.message}</li>)}</ul>
      )}
      {known && <p className="code-line" data-testid="error-code">{known.status > 0 && `${known.status} `}{known.code}</p>}
      {known?.correlationId && <p className="code-line" title="Correlation id: по нему ошибку находят в логах">id {known.correlationId}</p>}
      {onRetry && <button type="button" className="button small" data-testid="retry" onClick={onRetry}>Повторить</button>}
    </div>
  )
}

export function Loading({ label = 'Загружаем…' }: { label?: string }) {
  return <p className="loading" role="status" data-testid="loading"><span className="spinner" aria-hidden="true" />{label}</p>
}

export function Empty({ title, children }: { title: string; children?: ReactNode }) {
  return <div className="empty" data-testid="empty"><h2>{title}</h2>{children}</div>
}

/** Показывает загрузку, ошибку или данные. Уже показанные данные при обновлении не исчезают. */
export function Loader<T>({ of, children }: { of: { data: T | null; error: unknown; reload: () => Promise<void> }; children: (data: T) => ReactNode }) {
  return (
    <>
      <ErrorNote error={of.error} onRetry={() => void of.reload()} />
      {of.data !== null && of.data !== undefined ? children(of.data) : !of.error && <Loading />}
    </>
  )
}

interface FieldProps {
  label: string
  hint?: string
  error?: string
}

export function Field({ label, hint, error, ...input }: FieldProps & InputHTMLAttributes<HTMLInputElement>) {
  const id = useId()
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <input id={id} aria-invalid={error ? true : undefined} aria-describedby={hint || error ? `${id}-note` : undefined} {...input} />
      {(error || hint) && <p id={`${id}-note`} className={error ? 'field-error' : 'hint'}>{error ?? hint}</p>}
    </div>
  )
}

export function TextArea({ label, hint, error, ...input }: FieldProps & TextareaHTMLAttributes<HTMLTextAreaElement>) {
  const id = useId()
  return (
    <div className="field">
      <label htmlFor={id}>{label}</label>
      <textarea id={id} rows={3} aria-invalid={error ? true : undefined} aria-describedby={hint || error ? `${id}-note` : undefined} {...input} />
      {(error || hint) && <p id={`${id}-note`} className={error ? 'field-error' : 'hint'}>{error ?? hint}</p>}
    </div>
  )
}

export const fieldError = (error: unknown, name: string) => (error instanceof ApiError ? error.field(name) : undefined)

/** Номера страниц. Сколько их и сколько товаров, говорит сервер. */
export function Pager({ page, totalPages, onChange }: { page: number; totalPages: number; onChange: (page: number) => void }) {
  if (totalPages <= 1 && page === 0) return null
  return (
    <nav className="pager" aria-label="Страницы">
      <button type="button" className="button small" data-testid="page-prev" disabled={page <= 0} onClick={() => onChange(page - 1)}>Назад</button>
      {Array.from({ length: totalPages }, (_, i) => i).filter(i => i === 0 || i === totalPages - 1 || Math.abs(i - page) <= 2).map(i => (
        <button
          key={i} type="button" className="button small" data-testid={`page-${i + 1}`}
          aria-label={`Страница ${i + 1}`} aria-current={i === page ? 'page' : undefined} onClick={() => onChange(i)}
        >{i + 1}</button>
      ))}
      <button type="button" className="button small" data-testid="page-next" disabled={page + 1 >= totalPages} onClick={() => onChange(page + 1)}>Дальше</button>
    </nav>
  )
}

/** Неожиданный ответ сервера не должен превращать магазин в белый экран. */
export class Crash extends Component<{ children: ReactNode }, { error: Error | null }> {
  override state = { error: null as Error | null }

  static getDerivedStateFromError(error: Error) {
    return { error }
  }

  override render() {
    if (!this.state.error) return this.props.children
    return (
      <div className="note bad" role="alert" data-testid="crash">
        <p>Экран не смог показать ответ сервера: {this.state.error.message}</p>
        <button type="button" className="button small" onClick={() => this.setState({ error: null })}>Показать снова</button>
      </div>
    )
  }
}
