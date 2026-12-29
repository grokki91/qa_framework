"""Пример чужого автотеста для задания torn-thread. Запускается из test_observability.py через TestLab."""
import uuid

from brokers import eventually, headers, order_events
from stand import Shopper


def test_trace_reaches_kafka():
    me, trace = Shopper(), uuid.uuid4().hex
    assert me.add(3).ok
    order_id = me.order(traceparent=f"00-{trace}-00f067aa0ba902b7-01").json()["id"]
    event = eventually(lambda: order_events(order_id))[0]
    assert headers(event).get("traceparent", "").split("-")[1:2] == [trace]
