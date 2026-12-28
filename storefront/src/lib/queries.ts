/** Где в базе лежит всё, что относится к заказу. id — только цифры из адреса страницы. */
export const orderQueries = (id: string): { title: string; sql: string }[] => [
  { title: 'Заказ', sql: `SELECT * FROM orders WHERE id = ${id};` },
  { title: 'Состав', sql: `SELECT * FROM order_items WHERE order_id = ${id};` },
  { title: 'История статусов', sql: `SELECT * FROM order_history WHERE order_id = ${id} ORDER BY id;` },
  { title: 'Ключ идемпотентности', sql: `SELECT * FROM idempotency_keys WHERE order_id = ${id};` },
  { title: 'События, которые ещё не ушли в Kafka', sql: `SELECT * FROM outbox WHERE order_id = ${id} ORDER BY id;` },
  { title: 'Возвраты денег', sql: `SELECT * FROM refunds WHERE order_id = ${id};` },
  { title: 'Чат', sql: `SELECT * FROM chat_messages WHERE order_id = ${id} ORDER BY id;` },
  { title: 'Доставка', sql: `SELECT * FROM delivery.deliveries WHERE order_id = ${id};` },
  { title: 'Письма и SMS', sql: `SELECT * FROM delivery.notifications WHERE order_id = ${id} ORDER BY id;` },
]
