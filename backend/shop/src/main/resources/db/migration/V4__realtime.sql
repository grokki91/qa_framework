-- История статусов. Номер строки — это id события SSE
CREATE TABLE order_history (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id   BIGINT      NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    status     TEXT        NOT NULL,
    note       TEXT,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX order_history_order_ix ON order_history (order_id, id);

-- У заказов, созданных до обновления, известен только текущий статус
INSERT INTO order_history (order_id, status) SELECT id, status FROM orders ORDER BY id;

CREATE TABLE chat_messages (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id   BIGINT      NOT NULL REFERENCES orders (id) ON DELETE CASCADE,
    user_id    UUID        NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    author     TEXT        NOT NULL,
    role       TEXT        NOT NULL,
    -- Уникальность намеренно не закреплена в базе: за неё отвечает сервис (WS-4)
    client_id  TEXT        NOT NULL,
    text       TEXT        NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX chat_messages_order_ix ON chat_messages (order_id, id);
