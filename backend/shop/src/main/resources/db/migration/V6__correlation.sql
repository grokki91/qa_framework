-- Сквозной номер действия. Событие уходит в Kafka из другого потока, поэтому номер ждёт вместе с ним
ALTER TABLE outbox ADD COLUMN correlation_id TEXT;
