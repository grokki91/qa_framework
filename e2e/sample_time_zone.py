"""Пример чужого автотеста для задания night-order и laptop-time. Запускается из test_database.py и test_flaky.py через TestLab."""
from datetime import datetime

from db import migrate
from stand import API, Shopper


def test_archived_order_keeps_its_moment():
    admin = Shopper("admin@qa.local")
    migrate(admin)
    order = admin.get(f"{API}/admin/archive", params={"email": "client1@old.qa.local"}).json()[0]
    assert order["legacyNumber"] == "A-00001"
    assert datetime.fromisoformat(order["orderedAt"]) == datetime.fromisoformat("2023-01-01T07:13:00+03:00")
