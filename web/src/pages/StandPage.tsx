import { useState } from 'react'
import { api } from '../api'
import { Command, ErrorNote, PageTitle } from '../components'
import { useAction, useStand } from '../hooks'

export function StandPage() {
  const shopUrl = useStand().data?.shopUrl ?? 'http://localhost:8080'
  const action = useAction()
  const [done, setDone] = useState(false)

  return (
    <>
      <PageTitle title="Стенд">Всё, что нужно для подключения своими инструментами.</PageTitle>

      <section>
        <h2>Адреса</h2>
        <table>
          <tbody>
            <tr><th scope="row">REST API</th><td><code>{shopUrl}/api/v1</code></td></tr>
            <tr><th scope="row">Swagger</th><td><a href={`${shopUrl}/swagger-ui.html`} target="_blank" rel="noreferrer">{shopUrl}/swagger-ui.html</a></td></tr>
            <tr><th scope="row">OpenAPI</th><td><a href={`${shopUrl}/v3/api-docs`} target="_blank" rel="noreferrer">{shopUrl}/v3/api-docs</a></td></tr>
            <tr><th scope="row">PostgreSQL</th><td><code>localhost:5433</code>, база <code>shop</code>, логин и пароль <code>shop</code> (порт меняется в <code>.env</code>)</td></tr>
            <tr><th scope="row">Postman</th><td>файл <code>postman/qa-polygon.postman_collection.json</code></td></tr>
          </tbody>
        </table>
      </section>

      <section>
        <h2>Учётные записи</h2>
        <p>Пароль у всех одинаковый: <code>Password1</code>.</p>
        <table>
          <thead><tr><th>Email</th><th>Роль</th><th>Для чего</th></tr></thead>
          <tbody>
            <tr><td><code>buyer@qa.local</code></td><td>CUSTOMER</td><td>Покупатель с двумя заказами</td></tr>
            <tr><td><code>anna@qa.local</code></td><td>CUSTOMER</td><td>Второй покупатель для проверки доступа</td></tr>
            <tr><td><code>support@qa.local</code></td><td>SUPPORT</td><td>Двигает статусы заказов</td></tr>
            <tr><td><code>admin@qa.local</code></td><td>ADMIN</td><td>Управляет каталогом, видит сводку</td></tr>
          </tbody>
        </table>
        <Command>{`curl -s ${shopUrl}/api/v1/auth/login -H "Content-Type: application/json" -d '{"email":"buyer@qa.local","password":"Password1"}'`}</Command>
      </section>

      <section>
        <h2>Купоны и карты</h2>
        <table>
          <tbody>
            <tr><th scope="row"><code>WELCOME10</code></th><td>скидка 10%</td></tr>
            <tr><th scope="row"><code>BIG25</code></th><td>скидка 25% при сумме товаров от 5000</td></tr>
            <tr><th scope="row"><code>SUMMER24</code></th><td>скидка 50%, истёк 31 августа 2024 года</td></tr>
            <tr><th scope="row"><code>4242424242424242</code></th><td>оплата проходит</td></tr>
            <tr><th scope="row"><code>4000000000000002</code></th><td>банк отклоняет оплату</td></tr>
          </tbody>
        </table>
      </section>

      <section>
        <h2>Данные</h2>
        <p>Сброс удалит созданных пользователей, корзины и заказы и вернёт начальные данные. Включённые дефекты и прогресс не изменятся.</p>
        <button
          type="button" className="button" disabled={action.busy}
          onClick={() => action.run(async () => { setDone(false); await api.resetData(); setDone(true) })}
        >
          Сбросить данные магазина
        </button>
        {done && <p className="note note-good" role="status">Данные вернулись к начальным.</p>}
        <ErrorNote>{action.error}</ErrorNote>
      </section>
    </>
  )
}
