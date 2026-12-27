-- Доставки готовых заказов магазина. После сброса их возвращает DeliveryData
INSERT INTO deliveries (order_id, status, address, last_sequence) VALUES
    (1, 'DELIVERED', 'Москва, ул. Тестовая, 1', 0),
    (2, 'PREPARING', 'Казань, ул. Соседская, 5, кв. 12', 0),
    (3, 'IN_TRANSIT', 'Москва, ул. Тестовая, 1', 0)
ON CONFLICT DO NOTHING;
