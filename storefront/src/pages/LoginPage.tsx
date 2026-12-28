import { useState, type FormEvent } from 'react'
import { Navigate, useSearchParams } from 'react-router'
import { useAction } from '../hooks'
import { api } from '../lib/api'
import { useStore } from '../state'
import { ErrorNote, Field, fieldError } from '../ui'

/** Те же учётные записи, что на странице «Стенд» тренажёра. */
const accounts = [
  { email: 'buyer@qa.local', role: 'покупатель' },
  { email: 'anna@qa.local', role: 'другой покупатель' },
  { email: 'support@qa.local', role: 'поддержка' },
  { email: 'admin@qa.local', role: 'администратор' },
]

export function LoginPage() {
  const { user, notify } = useStore()
  const [params] = useSearchParams()
  const [isNew, setNew] = useState(false)
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [name, setName] = useState('')
  const { busy, error, run } = useAction()

  // Только путь внутри магазина: ссылка не должна уводить на чужой сайт
  const next = params.get('next') ?? '/'
  if (user) return <Navigate to={/^\/(?![/\\])/.test(next) ? next : '/'} replace />

  const submit = (e: FormEvent) => {
    e.preventDefault()
    void run(async () => {
      if (isNew) await api.register({ email, password, name })
      await api.login(email, password)
      notify(null)
    })
  }

  return (
    <div className="narrow">
      <h1>{isNew ? 'Регистрация' : 'Вход'}</h1>
      <div className="tabs" role="group" aria-label="Вход или регистрация">
        <button type="button" aria-pressed={!isNew} data-testid="tab-login" onClick={() => setNew(false)}>Войти</button>
        <button type="button" aria-pressed={isNew} data-testid="tab-register" onClick={() => setNew(true)}>Создать аккаунт</button>
      </div>
      <form className="card stack" onSubmit={submit} noValidate>
        {isNew && <Field label="Имя" name="name" autoComplete="name" data-testid="name" value={name} onChange={e => setName(e.target.value)} error={fieldError(error, 'name')} />}
        <Field label="Email" type="email" name="email" autoComplete="email" data-testid="email" value={email} onChange={e => setEmail(e.target.value)} error={fieldError(error, 'email')} />
        <Field
          label="Пароль" type="password" name="password" autoComplete={isNew ? 'new-password' : 'current-password'} data-testid="password"
          hint={isNew ? 'От 8 до 64 символов, минимум одна буква и одна цифра' : undefined}
          value={password} onChange={e => setPassword(e.target.value)} error={fieldError(error, 'password')}
        />
        <ErrorNote error={error} />
        <button type="submit" className="button primary wide" data-testid="submit" disabled={busy}>{isNew ? 'Зарегистрироваться' : 'Войти'}</button>
      </form>
      {!isNew && (
        <section className="demo">
          <h2>Готовые учётные записи</h2>
          <p className="soft">Пароль у всех <code>Password1</code>. Нажмите, чтобы заполнить форму.</p>
          <ul>
            {accounts.map(a => (
              <li key={a.email}>
                <button type="button" className="link" data-testid={`account-${a.email.split('@')[0]}`} onClick={() => { setEmail(a.email); setPassword('Password1') }}>{a.email}</button>
                <span className="soft">{a.role}</span>
              </li>
            ))}
          </ul>
        </section>
      )}
    </div>
  )
}
