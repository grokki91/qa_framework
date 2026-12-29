"""Пример чужого автотеста для задания long-search. Запускается из test_database.py через TestLab."""
from db import migrate, rows


def test_search_by_email_uses_index():
    migrate()
    plan = "\n".join(line for line, in rows("EXPLAIN SELECT * FROM archive_orders WHERE customer_email = 'client1@old.qa.local'"))
    assert "Seq Scan" not in plan, plan
