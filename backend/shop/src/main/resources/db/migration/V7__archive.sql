-- Как долго событие ждёт отправки и к какой трассировке относится
ALTER TABLE outbox ADD COLUMN created_at TIMESTAMPTZ NOT NULL DEFAULT now();
ALTER TABLE outbox ADD COLUMN trace_parent TEXT;

-- Выгрузка из старой программы, как есть: сумма — текст с запятой, время — московское без пояса
CREATE TABLE legacy_orders (
    number         TEXT PRIMARY KEY,
    customer_email TEXT      NOT NULL,
    phone          TEXT,
    amount         TEXT      NOT NULL,
    ordered_at     TIMESTAMP NOT NULL,
    state          TEXT      NOT NULL CHECK (state IN ('D', 'C')),
    note           TEXT
);

-- Сюда старые заказы переносит POST /admin/archive/migration, он же создаёт индекс по email.
-- Уникальность номера намеренно не закреплена в базе: за неё отвечает перенос (DB-4)
CREATE TABLE archive_orders (
    id             BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    legacy_number  TEXT           NOT NULL,
    customer_email TEXT           NOT NULL,
    phone          TEXT,
    amount         NUMERIC(12, 2) NOT NULL,
    ordered_at     TIMESTAMPTZ    NOT NULL,
    status         TEXT           NOT NULL CHECK (status IN ('DELIVERED', 'CANCELLED')),
    note           TEXT
);
