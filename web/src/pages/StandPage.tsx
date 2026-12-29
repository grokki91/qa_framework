import { useState } from 'react'
import { api } from '../api'
import { Command, ErrorNote, PageTitle, ToolLink } from '../components'
import { useAction, useStand } from '../hooks'

export function StandPage() {
  const links = useStand().data?.links
  const action = useAction()
  const [done, setDone] = useState(false)

  return (
    <>
      <PageTitle title="Стенд">Всё, что нужно для подключения своими инструментами.</PageTitle>

      <section>
        <h2>Адреса</h2>
        <table>
          <tbody>
            <tr><th scope="row">Веб-магазин</th><td><ToolLink to="storefront" />, сайт для покупателя, поддержки, администратора и курьера</td></tr>
            <tr><th scope="row">API магазина</th><td><code>{links?.shop}/api/v1</code>, <ToolLink to="shop" path="/swagger-ui.html">Swagger</ToolLink>, <ToolLink to="shop" path="/v3/api-docs">OpenAPI</ToolLink></td></tr>
            <tr><th scope="row">Страница товара</th><td><ToolLink to="shop" path="/storefront/products/1" />, обычный HTML с отзывами покупателей</td></tr>
            <tr><th scope="row">GraphQL</th><td><code>{links?.shop}/graphql</code>, <ToolLink to="shop" path="/graphiql">редактор GraphiQL</ToolLink></td></tr>
            <tr><th scope="row">SOAP</th><td><code>{links?.shop}/ws</code>, <ToolLink to="shop" path="/ws/billing.wsdl">WSDL</ToolLink>, нужен токен сотрудника</td></tr>
            <tr><th scope="row">gRPC</th><td><code>{links?.grpc}</code> без TLS, рефлексия включена, нужен токен сотрудника</td></tr>
            <tr><th scope="row">SSE</th><td><code>{links?.shop}/api/v1/orders/3/events</code>, нужен токен владельца заказа</td></tr>
            <tr><th scope="row">WebSocket</th><td><code>{links?.shop.replace('http', 'ws')}/chat</code>, токен — в первом сообщении</td></tr>
            <tr><th scope="row">Android</th><td>приложение из папки <code>android</code>, с эмулятора видит магазин по адресу <code>http://10.0.2.2:8080</code></td></tr>
            <tr><th scope="row">Доставка</th><td><code>{links?.delivery}/api/v1</code>, <ToolLink to="delivery" path="/swagger-ui.html">Swagger</ToolLink>, авторизация не нужна</td></tr>
            <tr><th scope="row">Kafka</th><td><code>{links?.kafka}</code>, <ToolLink to="kafkaConsole">веб-консоль</ToolLink></td></tr>
            <tr><th scope="row">RabbitMQ</th><td><code>{links?.rabbit}</code>, <ToolLink to="rabbitConsole">веб-консоль</ToolLink>, логин и пароль <code>qa</code></td></tr>
            <tr><th scope="row">PostgreSQL</th><td><code>{links?.postgres}</code>, база <code>shop</code>, логин и пароль <code>shop</code>. Таблицы доставки — в схеме <code>delivery</code></td></tr>
            <tr><th scope="row">Логи</th><td><ToolLink to="shop" path="/actuator/logfile">магазин</ToolLink>, <ToolLink to="delivery" path="/actuator/logfile">доставка</ToolLink></td></tr>
            <tr><th scope="row">Метрики</th><td><ToolLink to="shop" path="/actuator/prometheus">магазин</ToolLink>, <ToolLink to="delivery" path="/actuator/prometheus">доставка</ToolLink></td></tr>
            <tr><th scope="row">Наблюдаемость</th><td><ToolLink to="grafana">Grafana</ToolLink>, <ToolLink to="prometheus">Prometheus</ToolLink>, <ToolLink to="jaeger">Jaeger</ToolLink>. Запускаются отдельно, команда ниже</td></tr>
            <tr><th scope="row">Toxiproxy</th><td><code>{links?.toxiproxy}</code>, управляет связями между сервисами</td></tr>
            <tr><th scope="row">Postman</th><td>файл <code>postman/qa-polygon.postman_collection.json</code></td></tr>
          </tbody>
        </table>
      </section>

      <section>
        <h2>Топики и очереди</h2>
        <table>
          <thead><tr><th>Где</th><th>Кто пишет</th><th>Кто читает</th></tr></thead>
          <tbody>
            <tr><td><code>shop.orders</code></td><td>магазин</td><td>доставка</td></tr>
            <tr><td><code>suppliers.deliveries</code></td><td>поставщик, то есть вы</td><td>магазин</td></tr>
            <tr><td><code>delivery.events</code></td><td>доставка</td><td>магазин</td></tr>
            <tr><td>обменник <code>notifications</code></td><td>доставка</td><td>доставка, через <code>notifications.email</code> и <code>notifications.sms</code></td></tr>
            <tr><td><code>courier.tasks</code></td><td>доставка</td><td>курьер, то есть вы</td></tr>
            <tr><td>обменник <code>courier</code>, ключ <code>result</code></td><td>курьер, то есть вы</td><td>доставка</td></tr>
          </tbody>
        </table>
        <p className="muted">Недоставленное лежит в топиках с окончанием <code>.dlt</code> и очередях с окончанием <code>.dlq</code>.</p>
      </section>

      <section>
        <h2>Графики и трассировка</h2>
        <p>Grafana, Prometheus и Jaeger нужны не всегда, поэтому вместе со стендом не запускаются. Команда из корня проекта:</p>
        <Command>docker compose --profile observability up -d --wait</Command>
      </section>

      <section>
        <h2>Обрывы связи</h2>
        <p>Три связи идут через Toxiproxy: <code>delivery</code> (магазин → доставка), <code>kafka</code> (магазин → Kafka) и <code>rabbitmq</code> (доставка → RabbitMQ). Каждую можно оборвать или замедлить. Ваши инструменты подключаются напрямую, их это не касается.</p>
        <p>Оборвать:</p>
        <Command>{`curl -X POST ${links?.toxiproxy}/proxies/delivery -d '{"enabled": false}'`}</Command>
        <p>Замедлить на 5 секунд:</p>
        <Command>{`curl -X POST ${links?.toxiproxy}/proxies/delivery/toxics -d '{"type": "latency", "attributes": {"latency": 5000}}'`}</Command>
        <p>Починить всё сразу. То же делает сброс данных:</p>
        <Command>{`curl -X POST ${links?.toxiproxy}/reset`}</Command>
      </section>

      <section>
        <h2>Учётные записи</h2>
        <p>Пароль у всех одинаковый: <code>Password1</code>. После пяти неверных паролей подряд вход для этого email закрывается на минуту, сброс данных снимает блокировку.</p>
        <table>
          <thead><tr><th>Email</th><th>Роль</th><th>Для чего</th></tr></thead>
          <tbody>
            <tr><td><code>buyer@qa.local</code></td><td>CUSTOMER</td><td>Покупатель с двумя заказами</td></tr>
            <tr><td><code>anna@qa.local</code></td><td>CUSTOMER</td><td>Второй покупатель для проверки доступа</td></tr>
            <tr><td><code>support@qa.local</code></td><td>SUPPORT</td><td>Двигает статусы заказов, работает с бухгалтерией и складом</td></tr>
            <tr><td><code>admin@qa.local</code></td><td>ADMIN</td><td>Управляет каталогом, видит сводку</td></tr>
          </tbody>
        </table>
        <Command>{`curl -s ${links?.shop}/api/v1/auth/login -H "Content-Type: application/json" -d '{"email":"buyer@qa.local","password":"Password1"}'`}</Command>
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
        <p>Сброс удалит созданных пользователей, заказы, доставки и все сообщения в брокерах, починит связи и вернёт начальные данные. Включённые дефекты и прогресс не изменятся.</p>
        <button
          type="button" className="button" disabled={action.busy}
          onClick={() => action.run(async () => { setDone(false); await api.resetData(); setDone(true) })}
        >
          Сбросить данные стенда
        </button>
        {done && <p className="note note-good" role="status">Данные вернулись к начальным.</p>}
        <ErrorNote>{action.error}</ErrorNote>
      </section>
    </>
  )
}
