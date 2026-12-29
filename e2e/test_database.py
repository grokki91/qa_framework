"""Осторожно, спойлеры: решает задания раздела «База и миграции»."""
import re
import sys

import pytest

from db import migrate, rows, value
from stand import API, Shopper, answer, run_lab, start, status, wait_solved


def test_migration_on_healthy_stand():
    assert migrate() == migrate() == 2000
    assert value("SELECT count(DISTINCT legacy_number) FROM archive_orders") == 2000
    assert value("SELECT sum(amount) FROM archive_orders") == 9_079_190


def test_lost_parcel():
    start("lost-parcel")
    assert migrate() == 1980
    lost = rows("""
        SELECT l.note FROM legacy_orders l LEFT JOIN archive_orders a ON a.legacy_number = l.number
         WHERE a.id IS NULL AND l.note IS NOT NULL
    """)
    assert len(lost) == 1
    assert answer("lost-parcel", re.search(r"QA\{.+?}", lost[0][0]).group())


def test_kopecks_on_the_road():
    start("kopecks-on-the-road")
    migrate()
    lost = value("""
        SELECT (SELECT sum(replace(replace(amount, ' ', ''), ',', '.')::numeric) FROM legacy_orders) - (SELECT sum(amount) FROM archive_orders)
    """)
    assert answer("kopecks-on-the-road", str(int(lost)))


def test_encore():
    start("encore")
    migrate()
    assert status("encore") == "IN_PROGRESS"
    migrate()
    wait_solved("encore")


def test_half_price():
    start("half-price")
    admin = Shopper("admin@qa.local")
    prices = [{"productId": 3, "price": 1}, {"productId": 999, "price": 1}]
    assert admin.post(f"{API}/admin/prices", json={"prices": prices}).status_code == 404
    assert admin.get(f"{API}/products/3").json()["price"] == 1
    wait_solved("half-price")


@pytest.mark.parametrize("challenge, sample", [
    ("generous-report", "sample_report.py"),
    ("long-search", "sample_index.py"),
    ("night-order", "sample_time_zone.py"),
])
def test_autotest_challenges(challenge, sample):
    result = run_lab("--challenge", challenge, "--", sys.executable, "-m", "pytest", "-q", "--noconftest", sample)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"
