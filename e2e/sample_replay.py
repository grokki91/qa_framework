"""Пример чужого автотеста для задания while-you-were-away. Запускается из test_realtime.py через TestLab."""
from realtime import order_stream, statuses
from stand import API, Shopper


def test_missed_events_are_replayed():
    me = Shopper()
    me.add(3)
    order_id = me.order().json()["id"]
    last_id, _ = next(order_stream(me, order_id))

    me.pay(order_id)
    assert Shopper("support@qa.local").patch(f"{API}/orders/{order_id}/status", json={"status": "ASSEMBLING"}).ok
    assert statuses(me, order_id, 2, last_id) == ["PAID", "ASSEMBLING"]
