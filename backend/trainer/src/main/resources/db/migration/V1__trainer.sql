CREATE TABLE lab_state (
    id        INTEGER PRIMARY KEY DEFAULT 1 CHECK (id = 1),
    mode      TEXT NOT NULL,
    ref       TEXT,
    fault_ids TEXT NOT NULL DEFAULT '',
    flag_name TEXT
);
INSERT INTO lab_state (mode) VALUES ('CLEAN');

CREATE TABLE flags (
    name  TEXT PRIMARY KEY,
    value TEXT NOT NULL
);

CREATE TABLE challenge_progress (
    challenge_id TEXT PRIMARY KEY,
    started_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    solved_at    TIMESTAMPTZ,
    hints_used   INTEGER     NOT NULL DEFAULT 0,
    gave_up      BOOLEAN     NOT NULL DEFAULT FALSE,
    score        INTEGER     NOT NULL DEFAULT 0
);

CREATE TABLE hunts (
    id          BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    status      TEXT        NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'FINISHED', 'ABANDONED')),
    fault_ids   TEXT        NOT NULL,
    started_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at TIMESTAMPTZ
);

CREATE TABLE hunt_reports (
    hunt_id        BIGINT      NOT NULL REFERENCES hunts (id) ON DELETE CASCADE,
    requirement_id TEXT        NOT NULL,
    correct        BOOLEAN     NOT NULL,
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (hunt_id, requirement_id)
);

CREATE TABLE test_runs (
    id           BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    challenge_id TEXT,
    status       TEXT        NOT NULL DEFAULT 'RUNNING' CHECK (status IN ('RUNNING', 'COMPLETED', 'INVALID', 'ABORTED')),
    started_at   TIMESTAMPTZ NOT NULL DEFAULT now(),
    finished_at  TIMESTAMPTZ
);

CREATE TABLE test_run_steps (
    run_id      BIGINT  NOT NULL REFERENCES test_runs (id) ON DELETE CASCADE,
    position    INTEGER NOT NULL,
    -- NULL означает исправную версию
    fault_id    TEXT,
    exit_code   INTEGER,
    started_at  TIMESTAMPTZ,
    finished_at TIMESTAMPTZ,
    PRIMARY KEY (run_id, position)
);
