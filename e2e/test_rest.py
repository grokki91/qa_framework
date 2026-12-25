"""Осторожно, спойлеры: решает задания раздела REST и проверяет режимы тренажёра.

Доказывает, что каждое задание проходимо через открытые интерфейсы и что тренажёр это замечает.
Запуск: docker compose up -d --build --wait && pytest e2e
"""
import re
import sys
import time
import uuid
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path

import requests

from stand import API, Shopper, answer, run_lab, start, status, trainer, wait_solved

# --- задания -----------------------------------------------------------------

def test_lost_product():
    start("lost-product")

    def skus(**params):
        return [p["sku"] for p in requests.get(f"{API}/products", params={"sort": "id", **params}).json()["content"]]

    paged = [sku for page in range(3) for sku in skus(page=page, size=10)]
    (lost,) = set(skus(size=100)) - set(paged)
    assert not answer("lost-product", "EL-1001")
    assert answer("lost-product", lost)
    assert status("lost-product") == "SOLVED"


def test_expired_coupon():
    start("expired-coupon")
    me = Shopper()
    me.add(3)
    assert me.put(f"{API}/cart/coupon", json={"code": "SUMMER24"}).ok
    assert me.order().status_code == 201
    wait_solved("expired-coupon")


def test_talkative_error():
    start("talkative-error")
    leak = requests.get(f"{API}/products", params={"sort": "rating"})
    assert answer("talkative-error", re.search(r"QA\{.+?}", leak.text).group())


def test_negative_cart():
    start("negative-cart")
    me = Shopper()
    me.add(3)
    assert me.patch(f"{API}/cart/items/3", json={"quantity": -5}).ok
    order = me.order()
    assert order.status_code == 201 and order.json()["total"] < 0
    wait_solved("negative-cart")


def test_foreign_order():
    start("foreign-order")
    order = Shopper("buyer@qa.local").get(f"{API}/orders/2")
    assert answer("foreign-order", re.search(r"QA\{.+?}", order.text).group())


def test_foreign_order_flag_is_hidden_from_staff():
    start("foreign-order")
    order = Shopper("admin@qa.local").get(f"{API}/orders/2")
    assert order.ok and "QA{" not in order.text


def test_zombie_session():
    start("zombie-session")
    me = Shopper("buyer@qa.local")
    body = {"refreshToken": me.refresh_token}
    assert requests.post(f"{API}/auth/logout", json=body).status_code == 204
    assert requests.post(f"{API}/auth/refresh", json=body).status_code == 200
    wait_solved("zombie-session")


def test_self_made_admin():
    start("self-made-admin")
    assert Shopper("admin@qa.local").get(f"{API}/admin/summary").ok
    time.sleep(1)
    assert status("self-made-admin") == "IN_PROGRESS"

    me = Shopper()
    assert me.patch(f"{API}/users/me", json={"role": "ADMIN"}).ok
    assert me.get(f"{API}/admin/summary").ok
    wait_solved("self-made-admin")


def test_last_item():
    start("last-item")
    shoppers = [Shopper() for _ in range(5)]
    for shopper in shoppers:
        assert shopper.add(24).ok
    with ThreadPoolExecutor(5) as pool:
        codes = [r.status_code for r in pool.map(Shopper.order, shoppers)]
    assert codes.count(201) > 1
    assert requests.get(f"{API}/products/24").json()["stock"] < 0
    wait_solved("last-item")


def test_forgetful_key():
    start("forgetful-key")
    me = Shopper()
    key = {"Idempotency-Key": str(uuid.uuid4())}
    me.add(3)
    first = me.order(**key).json()["id"]
    assert me.order(**key).json()["id"] == first, "быстрый повтор защищён"
    me.add(3)
    time.sleep(5.5)
    assert me.order(**key).json()["id"] != first
    wait_solved("forgetful-key")


# --- проверка автотестов и охота ----------------------------------------------

def test_lost_kopeck():
    result = run_lab("--challenge", "lost-kopeck", "--", sys.executable, "-m", "pytest", "-q", "--noconftest", "sample_kopeck.py")
    assert result.returncode == 0, result.stdout + result.stderr
    assert status("lost-kopeck") == "SOLVED"


def test_broken_tests_are_rejected():
    result = run_lab("--", sys.executable, "-c", "raise SystemExit(1)")
    assert result.returncode == 2, result.stdout + result.stderr
    assert "на исправной версии" in result.stdout


def test_blind_hunt_hides_faults_until_finished():
    hunt = trainer("POST", "/hunts", json={"count": 3}).json()
    assert hunt["total"] == 3 and hunt["faults"] is None
    assert trainer("GET", "/stand").json()["faultIds"] is None

    finished = trainer("POST", f"/hunts/{hunt['id']}/finish").json()
    assert len(finished["faults"]) == 3
    assert trainer("GET", "/stand").json()["mode"] == "CLEAN"


def test_every_challenge_is_covered():
    """Новое задание без решения здесь не пройдёт незамеченным."""
    source = "".join(path.read_text(encoding="utf-8") for path in Path(__file__).parent.glob("test_*.py"))
    for challenge in trainer("GET", "/challenges").json():
        assert f'"{challenge["id"]}"' in source, f"Нет решения для {challenge['id']}"
