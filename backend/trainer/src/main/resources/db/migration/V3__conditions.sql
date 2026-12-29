-- Условия, в которых проверяется исправная версия, через запятую (StandConditions). Обычно пусто
ALTER TABLE test_run_steps ADD COLUMN conditions TEXT NOT NULL DEFAULT '';
