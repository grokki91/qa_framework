"""Осторожно, спойлеры: решает задания раздела «Логи, метрики и трассировка»."""
import os
import re
import sys
import time
import uuid

import pytest
import requests

from brokers import eventually, headers, order_events, rabbit_take
from chaos import broken
from observability import DELIVERY, log_lines, metric, series
from stand import API, Shopper, answer, run_lab, start, status, wait_solved


def new_order(shopper, **headers):
    assert shopper.add(3).ok
    order = shopper.order(**headers)
    assert order.status_code == 201, order.text
    return order.json()["id"]


def test_trace_and_action_go_through_the_whole_stand():
    me, support = Shopper(), Shopper("support@qa.local")
    order_id = new_order(me)
    assert me.pay(order_id).ok
    trace = "0af7651916cd43dd8448eb211c80319c"
    support.headers.update({"traceparent": f"00-{trace}-b7ad6b7169203331-01", "X-Correlation-Id": "whole-way"})
    for step in ("ASSEMBLING", "SHIPPED"):
        assert support.patch(f"{API}/orders/{order_id}/status", json={"status": step}).ok

    events = eventually(lambda: (found := order_events(order_id)) and len(found) == 4 and found)
    assert headers(events[-1])["traceparent"].split("-")[1] == trace
    task = eventually(lambda: rabbit_take("courier.tasks"))
    assert task["properties"]["headers"]["traceparent"].split("-")[1] == trace
    eventually(lambda: any("[whole-way]" in line and trace in line for line in log_lines(DELIVERY)))


def test_monitoring_sees_the_stand():
    """Prometheus, Grafana и Jaeger запускаются отдельным профилем, поэтому локально их может не быть."""
    prometheus, grafana, jaeger = "http://localhost:9091", "http://localhost:3002", "http://localhost:16686"
    try:
        requests.get(f"{prometheus}/-/ready", timeout=2)
    except requests.ConnectionError:
        if os.environ.get("REQUIRE_OBSERVABILITY"):
            raise
        pytest.skip("Профиль observability не запущен")

    def healthy_targets():
        targets = requests.get(f"{prometheus}/api/v1/targets").json()["data"]["activeTargets"]
        return {t["labels"]["job"] for t in targets if t["health"] == "up"} == {"shop", "delivery"}

    eventually(healthy_targets, timeout=30)
    assert len(requests.get(f"{prometheus}/api/v1/rules").json()["data"]["groups"][0]["rules"]) == 2
    eventually(lambda: requests.get(f"{grafana}/api/dashboards/uid/qa-polygon").ok, timeout=30)

    trace = uuid.uuid4().hex
    assert Shopper("buyer@qa.local").get(f"{API}/orders/3/tracking", headers={"traceparent": f"00-{trace}-00f067aa0ba902b7-01"}).ok

    def whole_trace():
        found = requests.get(f"{jaeger}/api/traces/{trace}")
        if not found.ok:
            return False
        (data,) = found.json()["data"]
        services = {p["serviceName"] for p in data["processes"].values()}
        return services == {"shop", "delivery"} and "courier.queue" in {s["operationName"] for s in data["spans"]}

    eventually(whole_trace, timeout=30)


def test_label_bomb():
    start("label-bomb")
    for _ in range(2):
        new_order(Shopper())
    found = series("shop_orders_total")
    assert len(found) == 2
    assert answer("label-bomb", re.search(r"\{(\w+)=", next(iter(found))).group(1))


def test_chatty_log():
    start("chatty-log")
    me = Shopper()
    order_id = new_order(me)
    assert me.pay(order_id).ok
    (line,) = [line for line in log_lines() if f"order={order_id} card=" in line]
    assert answer("chatty-log", re.search(r"QA\{.+?}", line).group())


def test_blind_alert():
    start("blind-alert")
    with broken("kafka"):
        new_order(Shopper())
        assert metric("shop_outbox_pending") == 0
        time.sleep(3.5)
        assert metric("shop_outbox_pending") == 0
    wait_solved("blind-alert")


def test_outbox_gauge_on_healthy_stand():
    with broken("kafka"):
        new_order(Shopper())
        assert metric("shop_outbox_pending") == 1
    eventually(lambda: metric("shop_outbox_pending") == 0, timeout=15)


def test_slow_witness():
    start("slow-witness")
    me = Shopper("buyer@qa.local")
    for _ in range(3):
        assert me.get(f"{API}/orders/3/tracking").json()["deliveryAvailable"]
    average = {
        name: metric(f"{name}_seconds_sum", DELIVERY) / metric(f"{name}_seconds_count", DELIVERY)
        for name in ("delivery_find", "courier_queue")
    }
    assert answer("slow-witness", max(average, key=average.get).replace("_", "."))


@pytest.mark.parametrize("challenge, sample", [
    ("optimistic-graph", "sample_order_counter.py"),
    ("silent-night", "sample_failure_log.py"),
    ("torn-thread", "sample_trace.py"),
])
def test_autotest_challenges(challenge, sample):
    result = run_lab("--challenge", challenge, "--", sys.executable, "-m", "pytest", "-q", "--noconftest", sample)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"
