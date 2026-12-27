"""Осторожно, спойлеры: решает задания раздела «Нагрузка, хаос и контракты» и проходит экзамен."""
import json
import re
import sys
import time

import pytest
import requests
from jsonschema import Draft202012Validator

from brokers import delivery_status, eventually, order_events, rabbit_take
from chaos import broken, in_parallel, median_seconds, seconds, slow
from stand import API, ROOT, Shopper, answer, run_lab, start, status, trainer, wait_solved

EVENT_SCHEMA = Draft202012Validator(json.loads((ROOT / "contracts/order-event.v1.schema.json").read_text(encoding="utf-8")))


def new_order(shopper):
    assert shopper.add(3).ok
    order = shopper.order()
    assert order.status_code == 201, order.text
    return order.json()["id"]


# --- исправная версия ----------------------------------------------------------

def test_order_page_survives_broken_and_slow_delivery():
    me = Shopper("buyer@qa.local")

    def track():
        response = me.get(f"{API}/orders/3/tracking")
        assert response.ok and response.json()["status"] == "SHIPPED", response.text
        return response.json()

    assert track()["delivery"]["status"] == "IN_TRANSIT"
    with broken("delivery"):
        assert trainer("GET", "/stand").json()["brokenLinks"] == ["delivery"]
        assert track() == {"orderId": 3, "status": "SHIPPED", "delivery": None, "deliveryAvailable": False}
    with slow("delivery", 10_000):
        assert seconds(track) < 2
    assert track()["deliveryAvailable"]


def test_events_survive_kafka_outage():
    me = Shopper()
    with broken("kafka"):
        order_id = new_order(me)
        time.sleep(8)  # дольше, чем магазин ждёт одну отправку
        assert me.pay(order_id).ok
    events = eventually(lambda: (found := order_events(order_id)) and len({m.value() for m in found}) == 2 and found, timeout=15)
    types = [json.loads(m.value())["eventType"] for m in events]
    assert set(types) == {"order.created", "order.paid"}
    eventually(lambda: delivery_status(order_id) == "PREPARING")
    for event in events:
        EVENT_SCHEMA.validate(json.loads(event.value()))


def test_courier_task_survives_rabbit_outage():
    me, support = Shopper(), Shopper("support@qa.local")
    order_id = new_order(me)
    assert me.pay(order_id).ok
    eventually(lambda: delivery_status(order_id) == "PREPARING")
    with broken("rabbitmq"):
        for step in ("ASSEMBLING", "SHIPPED"):
            assert support.patch(f"{API}/orders/{order_id}/status", json={"status": step}).ok
        time.sleep(3)
        assert "delivery" not in trainer("GET", "/stand").json()["unavailable"]
    task = eventually(lambda: rabbit_take("courier.tasks"), timeout=15)
    assert json.loads(task["payload"])["orderId"] == order_id


# --- задания -------------------------------------------------------------------

def test_rush_hour():
    start("rush-hour")

    def open_product():
        assert requests.get(f"{API}/products/3").ok

    open_product()
    alone = median_seconds(open_product)
    requests_total = 20 * 5
    took = seconds(lambda: in_parallel(20, lambda _: [open_product() for _ in range(5)]))
    # Закон Литтла: одновременно в работе = пропускная способность × время обработки
    assert answer("rush-hour", str(round(requests_total / took * alone)))


def test_someone_elses_face():
    start("someone-elses-face")
    buyer, anna = Shopper("buyer@qa.local"), Shopper("anna@qa.local")

    def whose(i):
        me = (buyer, anna)[i % 2]
        return me is buyer, requests.get(f"{API}/users/me", headers=me.headers).json()["email"]

    assert {buyer_asked for buyer_asked, email in in_parallel(10, whose) if buyer_asked != (email == "buyer@qa.local")}
    wait_solved("someone-elses-face")


def test_broken_bridge():
    start("broken-bridge")
    with broken("delivery"):
        failure = Shopper("buyer@qa.local").get(f"{API}/orders/3/tracking")
    assert failure.status_code == 500
    assert answer("broken-bridge", re.search(r"QA\{.+?}", failure.text).group())


def test_kafka_nap():
    start("kafka-nap")
    me = Shopper()
    with broken("kafka"):
        order_id = new_order(me)
        time.sleep(12)
    wait_solved("kafka-nap")
    assert me.pay(order_id).ok
    paid = eventually(lambda: order_events(order_id), timeout=15)
    assert json.loads(paid[0].value())["eventType"] == "order.paid", "событие о создании потеряно"


def test_wrong_clock():
    start("wrong-clock")
    order_id = new_order(Shopper())
    event = json.loads(eventually(lambda: order_events(order_id))[0].value())
    (violation,) = EVENT_SCHEMA.iter_errors(event)
    assert answer("wrong-clock", violation.path[0])


@pytest.mark.parametrize("challenge, sample", [
    ("tired-shop", "sample_soak.py"),
    ("domino", "sample_domino.py"),
    ("polite-lie", "sample_provider_contract.py"),
])
def test_autotest_challenges(challenge, sample):
    result = run_lab("--challenge", challenge, "--", sys.executable, "-m", "pytest", "-q", "--noconftest", sample)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"


# --- экзамен -------------------------------------------------------------------

def test_exam():
    exam = trainer("POST", "/exams").json()
    assert exam["hidden"] == 5 and exam["result"] is None
    assert trainer("GET", "/stand").json()["faultIds"] is None
    path = f"/exams/{exam['id']}"
    for requirement in ("ORD-4", "CAT-2"):
        trainer("PUT", f"{path}/reports/{requirement}")
    assert trainer("DELETE", f"{path}/reports/CAT-2").json()["reports"] == ["ORD-4"]

    early = run_lab("--exam", "--", sys.executable, "-c", "pass")
    assert early.returncode == 2 and "первую часть" in early.stderr
    assert trainer("POST", f"{path}/finish-hunt").json()["status"] == "TESTING"

    run_lab("--exam", "--", sys.executable, "-c", "pass", timeout=300)
    finished = trainer("GET", "/exams").json()[0]
    assert finished["status"] == "FINISHED"
    assert finished["result"]["testRun"]["total"] == 10 and finished["result"]["testScore"] == 0
    assert len(finished["result"]["faults"]) == 5
    assert trainer("GET", "/stand").json()["mode"] == "CLEAN"
