CREATE TABLE exams (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    status      TEXT        NOT NULL DEFAULT 'HUNTING' CHECK (status IN ('HUNTING', 'TESTING', 'FINISHED', 'ABANDONED')),
    fault_ids   TEXT        NOT NULL,
    started_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    expires_at  TIMESTAMPTZ NOT NULL,
    finished_at TIMESTAMPTZ
);

CREATE TABLE exam_reports (
    exam_id        BIGINT NOT NULL REFERENCES exams (id) ON DELETE CASCADE,
    requirement_id TEXT   NOT NULL,
    PRIMARY KEY (exam_id, requirement_id)
);

-- Прогон второй части экзамена. У обычных прогонов пусто
ALTER TABLE test_runs ADD COLUMN exam_id BIGINT REFERENCES exams (id) ON DELETE CASCADE;
