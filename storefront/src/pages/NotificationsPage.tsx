import { Link } from 'react-router'
import { useLoad } from '../hooks'
import { api, type Notification, type User } from '../lib/api'
import { date } from '../lib/format'
import { useStore } from '../state'
import { Empty, Loader } from '../ui'

const channels: Record<string, string> = { email: 'Письмо', sms: 'SMS' }

/** Служба доставки знает только получателя, поэтому письма ищутся по email, а SMS — по телефону из профиля. */
async function load(user: User): Promise<Notification[]> {
  const found = await Promise.all([user.email, user.phone].filter(r => r !== null).map(api.notifications))
  return found.flat().sort((a, b) => b.sentAt.localeCompare(a.sentAt))
}

export function NotificationsPage() {
  const user = useStore().user!
  // Письмо появляется через Kafka и RabbitMQ, спустя секунду-другую после действия
  const notifications = useLoad(() => load(user), `${user.email} ${user.phone}`, 3_000)
  return (
    <>
      <h1>Мои уведомления</h1>
      <p className="soft intro">Письма на <b>{user.email}</b>{user.phone ? <> и SMS на <b>{user.phone}</b></> : <>. Чтобы получать SMS об отправке, укажите телефон в <Link to="/profile">профиле</Link></>}.</p>
      <Loader of={notifications}>
        {list => list.length === 0
          ? <Empty title="Уведомлений нет"><p>Первое письмо придёт после оформления заказа.</p></Empty>
          : (
            <ul className="letters" data-testid="notifications">
              {list.map((n, i) => (
                <li key={i} data-testid="notification" data-channel={n.channel}>
                  <span className="status">{channels[n.channel] ?? n.channel}</span>
                  <p data-testid="notification-text">{n.orderId ? <Link to={`/orders/${n.orderId}`}>{n.text}</Link> : n.text}</p>
                  <span className="soft">{date(n.sentAt)}{n.attempts > 1 && `, попыток: ${n.attempts}`}</span>
                </li>
              ))}
            </ul>
          )}
      </Loader>
    </>
  )
}
