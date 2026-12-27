// Стартовый нагрузочный сценарий для k6. Запуск из корня проекта:
//   docker compose run --rm k6 run catalog.js
import http from 'k6/http'
import { check } from 'k6'

const API = `${__ENV.SHOP_URL || 'http://localhost:8080'}/api/v1`

export const options = {
  vus: 5,
  duration: '10s',
  // Порог превращает замер в тест: если он нарушен, k6 завершится с ошибкой
  thresholds: {
    http_req_failed: ['rate<0.01'],
    http_req_duration: ['p(95)<300'],
  },
}

export default function () {
  const response = http.get(`${API}/products?size=10`)
  check(response, {
    'статус 200': r => r.status === 200,
    'на странице 10 товаров': r => r.json('content').length === 10,
  })
}

// Что ещё проверить: карточку товара и 20 покупателей (LOAD-1), долгую нагрузку (LOAD-2),
// содержимое ответов, а не только статус (LOAD-3)
