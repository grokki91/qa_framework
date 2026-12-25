"""Осторожно, спойлеры: решает задания раздела «Kafka и RabbitMQ» и проверяет сквозной сценарий."""
import json
import sys
import uuid

import requests

from brokers import (
    RABBIT, delivery_status, eventually, headers, kafka_read, kafka_send, notifications, order_events, rabbit_http,
    rabbit_publish, rabbit_take,
)
from stand import API, Shopper, answer, run_lab, start, status, trainer, wait_solved


def stock(product_id):
    return requests.get(f"{API}/products/{product_id}").json()["stock"]


def new_order(shopper):
    shopper.add(3)
    return shopper.order().json()["id"]


def ship(order_id):
    support = Shopper("support@qa.local")
    for step in ("ASSEMBLING", "SHIPPED"):
        assert support.patch(f"{API}/orders/{order_id}/status", json={"status": step}).ok


# --- исправная версия ----------------------------------------------------------

def test_order_travels_through_every_system():
    me = Shopper("buyer@qa.local")
    order_id = new_order(me)
    assert me.pay(order_id).ok
    ship(order_id)

    task = json.loads(eventually(lambda: rabbit_take("courier.tasks"))["payload"])
    assert task["orderId"] == order_id
    assert rabbit_publish("courier", "result", {"taskId": task["taskId"], "status": "DELIVERED"})

    eventually(lambda: me.get(f"{API}/orders/{order_id}").json()["status"] == "DELIVERED")
    eventually(lambda: delivery_status(order_id) == "DELIVERED")
    eventually(lambda: len(notifications(orderId=order_id)) == 5)
    assert sorted(n["channel"] for n in notifications(orderId=order_id)) == ["email"] * 4 + ["sms"]
    assert [headers(e)["event-type"] for e in order_events(order_id)] == [
        "order.created", "order.paid", "order.assembling", "order.shipped", "order.delivered",
    ]


def test_new_world_starts_with_empty_brokers():
    order_id = new_order(Shopper())
    kafka_send("suppliers.deliveries", "{broken")
    rabbit_publish("notifications", "email.test", "{broken")
    eventually(lambda: order_events(order_id) and kafka_read("suppliers.deliveries.dlt"))

    trainer("POST", "/stand/reset-data")
    for topic in ("shop.orders", "suppliers.deliveries", "suppliers.deliveries.dlt"):
        assert kafka_read(topic) == []
    assert rabbit_take("notifications.dlq") is None
    assert delivery_status(order_id) is None and notifications() == []


# --- задания -------------------------------------------------------------------

def test_double_truck():
    start("double-truck")
    before = stock(3)
    supply = {"supplyId": "S-1", "sku": "EL-1003", "quantity": 10}
    kafka_send("suppliers.deliveries", supply)
    kafka_send("suppliers.deliveries", supply)
    eventually(lambda: stock(3) == before + 20)
    wait_solved("double-truck")


def test_mail_to_nowhere():
    start("mail-to-nowhere")
    spy = f"spy-{uuid.uuid4()}"
    assert rabbit_http.put(f"{RABBIT}/queues/%2F/{spy}", json={"auto_delete": False, "durable": True}).ok
    try:
        assert rabbit_http.post(f"{RABBIT}/bindings/%2F/e/notifications/q/{spy}", json={"routing_key": "#"}).ok
        me = Shopper()
        assert me.post(f"{API}/orders/{new_order(me)}/cancel").ok
        eventually(lambda: "created" in (rabbit_take(spy) or {}).get("routing_key", ""))
        assert answer("mail-to-nowhere", eventually(lambda: rabbit_take(spy))["routing_key"])
    finally:
        rabbit_http.delete(f"{RABBIT}/queues/%2F/{spy}")


def test_phantom_payment():
    start("phantom-payment")
    me = Shopper()
    order_id = new_order(me)
    assert me.pay(order_id, "4000000000000002").status_code == 402
    phantom = eventually(lambda: [e for e in order_events(order_id) if headers(e)["event-type"] == "order.paid"])[0]
    assert answer("phantom-payment", headers(phantom)["debug-trace"])


def test_poison_pill():
    start("poison-pill")
    kafka_send("suppliers.deliveries", "{broken")
    wait_solved("poison-pill")

    trainer("POST", "/stand/clean")
    before = stock(3)
    kafka_send("suppliers.deliveries", {"supplyId": "S-2", "sku": "EL-1003", "quantity": 1})
    eventually(lambda: stock(3) == before + 1)


def test_event_order():
    result = run_lab("--challenge", "event-order", "--", sys.executable, "-m", "pytest", "-q", "--noconftest", "sample_partition.py")
    assert result.returncode == 0, result.stdout + result.stderr
    assert status("event-order") == "SOLVED"


def test_silent_death():
    start("silent-death")
    rabbit_publish("notifications", "email.test", {
        "notificationId": "n-1", "channel": "email", "recipient": "x@bounce.qa.local", "text": "Привет",
    })
    eventually(lambda: status("silent-death") == "SOLVED")
    assert rabbit_take("notifications.dlq") is None


def test_back_in_time():
    start("back-in-time")
    me = Shopper()
    order_id = new_order(me)
    me.pay(order_id)
    ship(order_id)
    eventually(lambda: delivery_status(order_id) == "IN_TRANSIT")

    old = next(e for e in order_events(order_id) if headers(e)["event-type"] == "order.paid")
    kafka_send("shop.orders", {**json.loads(old.value()), "eventId": str(uuid.uuid4())}, key=str(order_id))
    eventually(lambda: delivery_status(order_id) == "PREPARING")
    wait_solved("back-in-time")


def test_fake_courier():
    start("fake-courier")
    me = Shopper()
    order_id = new_order(me)
    rabbit_publish("courier", "result", {"taskId": str(uuid.uuid4()), "status": "DELIVERED", "orderId": order_id})
    eventually(lambda: me.get(f"{API}/orders/{order_id}").json()["status"] == "DELIVERED")
    wait_solved("fake-courier")
