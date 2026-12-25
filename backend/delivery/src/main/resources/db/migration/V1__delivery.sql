CREATE TABLE deliveries (
    order_id      BIGINT PRIMARY KEY,
    status        TEXT        NOT NULL
        CHECK (status IN ('AWAITING_PAYMENT', 'PREPARING', 'IN_TRANSIT', 'DELIVERED', 'CANCELLED')),
    address       TEXT        NOT NULL,
    last_sequence INTEGER     NOT NULL,
    task_id       UUID UNIQUE,
    updated_at    TIMESTAMPTZ NOT NULL DEFAULT now()
);

-- Уже обработанные события: повторная доставка из Kafka не должна повторить действие
CREATE TABLE processed_events (
    event_id     UUID PRIMARY KEY,
    processed_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE notifications (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    -- Уникальность намеренно не закреплена в базе: за неё отвечает обработчик (NTF-3)
    notification_id TEXT        NOT NULL,
    channel         TEXT        NOT NULL,
    recipient       TEXT        NOT NULL,
    order_id        BIGINT,
    text            TEXT        NOT NULL,
    attempts        INTEGER     NOT NULL,
    sent_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX notifications_id_ix ON notifications (notification_id);
