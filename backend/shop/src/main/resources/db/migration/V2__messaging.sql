-- Номер последнего события заказа: по нему получатель отличает новое событие от устаревшего
ALTER TABLE orders ADD COLUMN event_sequence INTEGER NOT NULL DEFAULT 0;

-- Событие записывается в одной транзакции с изменением заказа и только потом уходит в Kafka
CREATE TABLE outbox (
    id         BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    order_id   BIGINT NOT NULL,
    sequence   INTEGER NOT NULL,
    event_id   UUID   NOT NULL,
    event_type TEXT   NOT NULL,
    payload    TEXT   NOT NULL,
    debug      TEXT
);

CREATE TABLE supplies (
    supply_id  TEXT PRIMARY KEY,
    sku        TEXT        NOT NULL,
    quantity   INTEGER     NOT NULL,
    applied_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
