import { useEffect, useState, type ChangeEvent, type FormEvent } from 'react'
import { useNavigate } from 'react-router'
import { useAction, useLoad } from '../hooks'
import { api, type User } from '../lib/api'
import { date } from '../lib/format'
import { ApiError } from '../lib/http'
import { useStore } from '../state'
import { ErrorNote, Field, fieldError, Loader } from '../ui'

const roles: Record<string, string> = { CUSTOMER: 'Покупатель', SUPPORT: 'Поддержка', ADMIN: 'Администратор' }

export function ProfilePage() {
  const { setUser } = useStore()
  const navigate = useNavigate()
  const me = useLoad(() => api.me(), 'me')
  const { busy, error, run } = useAction()
  return (
    <>
      <h1>Профиль</h1>
      <Loader of={me}>
        {user => (
          <div className="profile">
            <section className="card stack">
              <Avatar user={user} />
              <dl className="facts">
                <div><dt>Email</dt><dd data-testid="profile-email">{user.email}</dd></div>
                <div><dt>Роль</dt><dd data-testid="profile-role">{roles[user.role] ?? user.role}</dd></div>
                <div><dt>С нами с</dt><dd>{date(user.createdAt)}</dd></div>
              </dl>
              <ErrorNote error={error} />
              <button type="button" className="button" data-testid="logout" disabled={busy} onClick={() => void run(async () => { await api.logout(); navigate('/') })}>Выйти</button>
            </section>
            <Details user={user} onSaved={next => { me.set(next); setUser(next) }} />
            <Password email={user.email} />
          </div>
        )}
      </Loader>
    </>
  )
}

function Details({ user, onSaved }: { user: User; onSaved: (user: User) => void }) {
  const [name, setName] = useState(user.name)
  const [phone, setPhone] = useState(user.phone ?? '')
  const [saved, setSaved] = useState(false)
  const { busy, error, run } = useAction()
  const submit = (e: FormEvent) => {
    e.preventDefault()
    setSaved(false)
    void run(async () => {
      // Пустой телефон — «не менять»: стереть его API не умеет
      onSaved(await api.updateProfile({ name, phone: phone || null }))
      setSaved(true)
    })
  }
  return (
    <form className="card stack" onSubmit={submit} noValidate>
      <h2>Данные</h2>
      <Field label="Имя" autoComplete="name" data-testid="profile-name" value={name} onChange={e => setName(e.target.value)} error={fieldError(error, 'name')} />
      <Field label="Телефон" type="tel" autoComplete="tel" hint="От 10 до 15 цифр, можно с плюсом. На него придёт SMS об отправке заказа" data-testid="profile-phone" value={phone} onChange={e => setPhone(e.target.value)} error={fieldError(error, 'phone')} />
      <ErrorNote error={error} />
      {saved && <p className="note good" role="status" data-testid="profile-saved">Сохранено.</p>}
      <button type="submit" className="button primary" data-testid="profile-save" disabled={busy}>Сохранить</button>
    </form>
  )
}

function Password({ email }: { email: string }) {
  const [currentPassword, setCurrent] = useState('')
  const [newPassword, setNew] = useState('')
  const [saved, setSaved] = useState(false)
  const { busy, error, run } = useAction()
  const submit = (e: FormEvent) => {
    e.preventDefault()
    setSaved(false)
    void run(async () => {
      await api.changePassword({ currentPassword, newPassword })
      // Смена пароля завершает все сессии, и эту тоже. Входим заново, чтобы не выгонять пользователя
      await api.login(email, newPassword)
      setCurrent('')
      setNew('')
      setSaved(true)
    })
  }
  return (
    <form className="card stack" onSubmit={submit} noValidate>
      <h2>Пароль</h2>
      <Field label="Текущий пароль" type="password" autoComplete="current-password" data-testid="current-password" value={currentPassword} onChange={e => setCurrent(e.target.value)} error={fieldError(error, 'currentPassword')} />
      <Field label="Новый пароль" type="password" autoComplete="new-password" hint="От 8 до 64 символов, минимум одна буква и одна цифра" data-testid="new-password" value={newPassword} onChange={e => setNew(e.target.value)} error={fieldError(error, 'newPassword')} />
      <ErrorNote error={error} />
      {saved && <p className="note good" role="status" data-testid="password-saved">Пароль изменён. На других устройствах нужно войти заново.</p>}
      <button type="submit" className="button primary" data-testid="password-save" disabled={busy}>Сменить пароль</button>
    </form>
  )
}

function Avatar({ user }: { user: User }) {
  const image = useLoad(() => api.avatar(user.id).catch(e => {
    // Аватара ещё нет — это не ошибка
    if (e instanceof ApiError && e.code === 'AVATAR_NOT_FOUND') return new Blob()
    throw e
  }), user.id)
  const [url, setUrl] = useState<string | null>(null)
  const { busy, error, run } = useAction()

  useEffect(() => {
    if (!image.data?.size) return setUrl(null)
    const next = URL.createObjectURL(image.data)
    setUrl(next)
    return () => URL.revokeObjectURL(next)
  }, [image.data])

  const upload = (e: ChangeEvent<HTMLInputElement>) => {
    const input = e.target
    const file = input.files?.[0]
    if (!file) return
    void run(async () => {
      try {
        await api.uploadAvatar(file)
        await image.reload()
      } finally {
        input.value = '' // иначе тот же файл не выбрать второй раз
      }
    })
  }

  return (
    <div className="avatar-row">
      {url
        ? <img className="avatar" src={url} alt={`Аватар. Тип файла: ${image.data?.type}`} data-testid="avatar" data-type={image.data?.type} />
        : <span className="avatar" aria-hidden="true">{user.name.slice(0, 1)}</span>}
      <div className="stack">
        <h2 data-testid="profile-title">{user.name}</h2>
        <label className="button small file">
          {busy ? 'Загружаем…' : 'Сменить аватар'}
          <input type="file" className="visually-hidden" data-testid="avatar-file" disabled={busy} onChange={upload} />
        </label>
      </div>
      <ErrorNote error={error ?? image.error} />
    </div>
  )
}
