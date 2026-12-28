import { useState } from 'react'
import { useAction, useLoad } from '../hooks'
import { api, type Delivery } from '../lib/api'
import { date } from '../lib/format'
import { Empty, ErrorNote, Loader } from '../ui'

/** Вход не нужен: в API доставки нет авторизации. */
export function CourierPage() {
  const deliveries = useLoad(() => api.deliveries('IN_TRANSIT'), 'in-transit', 3_000)
  return (
    <>
      <h1>Доставки в пути</h1>
      <p className="soft intro">Кнопка отправляет сообщение в обменник RabbitMQ <code>courier</code> с ключом <code>result</code>. Очередь <code>courier.tasks</code> эта страница не читает: задачи в ней остаются вам.</p>
      <Loader of={deliveries}>
        {list => list.length === 0
          ? <Empty title="Везти нечего"><p>Заказ появится здесь, когда поддержка его отправит.</p></Empty>
          : <ul className="deliveries" data-testid="deliveries">{list.map(d => <Row key={d.orderId} delivery={d} />)}</ul>}
      </Loader>
    </>
  )
}

function Row({ delivery }: { delivery: Delivery }) {
  const { busy, error, run } = useAction()
  const [sent, setSent] = useState(false)
  const taskId = delivery.courierTaskId
  return (
    <li className="card stack" data-testid={`delivery-${delivery.orderId}`}>
      <div className="order-head"><h2>Заказ № {delivery.orderId}</h2><span className="soft">в пути с {date(delivery.updatedAt)}</span></div>
      <p data-testid="delivery-address">{delivery.address}</p>
      {taskId
        ? <p className="soft">Задача <code data-testid="task-id">{taskId}</code></p>
        : <p className="soft">Это готовый заказ стенда: задачи курьеру по нему не было, поэтому завершить его может только поддержка.</p>}
      <ErrorNote error={error} />
      {sent && <p className="note good" role="status" data-testid="courier-sent">Сообщение отправлено. Заказ исчезнет из списка, когда служба доставки его обработает.</p>}
      <button
        type="button" className="button primary" data-testid="deliver" disabled={busy || !taskId}
        onClick={() => void run(async () => { await api.courierResult(taskId!); setSent(true) })}
      >Доставлено</button>
    </li>
  )
}
