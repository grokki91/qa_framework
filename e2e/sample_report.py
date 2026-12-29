"""Пример чужого автотеста для задания generous-report. Запускается из test_database.py через TestLab."""
from stand import API, Shopper


def test_report_matches_summary():
    me, admin = Shopper(), Shopper("admin@qa.local")
    assert me.add(3).ok and me.add(14, 2).ok
    assert me.pay(me.order().json()["id"]).ok
    report, summary = (admin.get(f"{API}/admin/{path}").json() for path in ("reports/sales", "summary"))
    assert report["revenue"] == summary["revenue"]
