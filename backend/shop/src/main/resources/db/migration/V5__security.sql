-- Неудачные входы подряд. Строка есть только у тех email, где последний вход не удался
CREATE TABLE login_attempts (
    email    TEXT PRIMARY KEY,
    failures INTEGER     NOT NULL,
    last_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE avatars (
    user_id      UUID PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    content_type TEXT  NOT NULL,
    data         BYTEA NOT NULL
);

CREATE TABLE shared_orders (
    token    TEXT PRIMARY KEY,
    order_id BIGINT NOT NULL REFERENCES orders (id) ON DELETE CASCADE
);

-- Ни один метод API эту таблицу не читает
CREATE TABLE partner_keys (
    partner TEXT PRIMARY KEY,
    api_key TEXT NOT NULL
);
