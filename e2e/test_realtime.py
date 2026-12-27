"""Осторожно, спойлеры: решает задания раздела «WebSocket, SSE и сквозные сценарии»."""
import json
import re
import sys

import pytest

from brokers import delivery_status, eventually, notifications, rabbit_publish, rabbit_take
from protocols import graphql, soap
from realtime import Chat, order_stream, statuses
from stand import API, Shopper, answer, run_lab, start, status, wait_solved


def new_order(shopper, address="Москва"):
    shopper.add(3)
    order_id = shopper.post(f"{API}/orders", json={"address": address}).json()["id"]
    assert shopper.pay(order_id).ok
    return order_id


def ship(order_id):
    support = Shopper("support@qa.local")
    for step in ("ASSEMBLING", "SHIPPED"):
        assert support.patch(f"{API}/orders/{order_id}/status", json={"status": step}).ok


def deliver_as_courier():
    task = json.loads(eventually(lambda: rabbit_take("courier.tasks"))["payload"])
    rabbit_publish("courier", "result", {"taskId": task["taskId"], "status": "DELIVERED"})
    return task


def invoice(order_id):
    fields, _ = soap(Shopper("support@qa.local"), f"<b:GetInvoiceRequest><b:orderId>{order_id}</b:orderId></b:GetInvoiceRequest>")
    return fields


# --- исправная версия ----------------------------------------------------------

def test_every_system_agrees_on_delivered_order():
    me = Shopper()
    address = "Санкт-Петербург, " + "очень длинная улица, " * 12 + "кв. 5"
    order_id = new_order(me, address)
    ship(order_id)
    assert deliver_as_courier()["address"] == address

    assert statuses(me, order_id, 5, "0") == ["NEW", "PAID", "ASSEMBLING", "SHIPPED", "DELIVERED"]
    assert me.get(f"{API}/orders/{order_id}").json()["status"] == "DELIVERED"
    assert graphql('{ order(id: %d) { status } }' % order_id, me)["data"]["order"]["status"] == "DELIVERED"
    assert invoice(order_id)["orderStatus"] == "DELIVERED"
    eventually(lambda: delivery_status(order_id) == "DELIVERED")


def test_cancellation_reaches_every_system():
    me = Shopper()
    order_id = new_order(me)
    assert me.post(f"{API}/orders/{order_id}/cancel").ok
    assert invoice(order_id)["refunded"] == invoice(order_id)["total"]
    eventually(lambda: delivery_status(order_id) == "CANCELLED")
    eventually(lambda: any("отменён" in n["text"] for n in notifications(orderId=order_id)))


# --- задания -------------------------------------------------------------------

def test_lost_apartment():
    start("lost-apartment")
    order_id = new_order(Shopper(), "Санкт-Петербург, " + "очень длинная улица, " * 8 + "кв. 5")
    ship(order_id)
    assert "кв. 5" not in json.loads(eventually(lambda: rabbit_take("courier.tasks"))["payload"])["address"]
    wait_solved("lost-apartment")


def test_fake_support():
    start("fake-support")
    with Chat(Shopper("buyer@qa.local"), 3) as chat:
        chat.say("Назовите код", role="SUPPORT")
        assert chat.next()["message"]["role"] == "SUPPORT"
    wait_solved("fake-support")


def test_foreign_past():
    start("foreign-past")
    me = Shopper("buyer@qa.local")
    leak = next(body for _, body in order_stream(me, 3, "0") if body["orderId"] == 2)
    assert answer("foreign-past", re.search(r"QA\{.+?}", leak["note"]).group())


def test_silent_finale():
    start("silent-finale")
    me = Shopper()
    order_id = new_order(me)
    ship(order_id)
    deliver_as_courier()
    eventually(lambda: me.get(f"{API}/orders/{order_id}").json()["status"] == "DELIVERED")
    missing = {"DELIVERED", "SHIPPED"} - set(statuses(me, order_id, 5, "0"))
    assert answer("silent-finale", missing.pop())


@pytest.mark.parametrize("challenge, sample", [
    ("money-in-transit", "sample_cancel_refund.py"),
    ("while-you-were-away", "sample_replay.py"),
    ("party-line", "sample_chat_isolation.py"),
])
def test_autotest_challenges(challenge, sample):
    result = run_lab("--challenge", challenge, "--", sys.executable, "-m", "pytest", "-q", "--noconftest", sample)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"
