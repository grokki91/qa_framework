"""Пример чужого автотеста для задания event-order. Запускается из test_messaging.py через TestLab."""
from brokers import eventually, order_events
from stand import Shopper


def test_order_events_share_key_and_partition():
    me = Shopper()
    me.add(3)
    order_id = me.order().json()["id"]
    me.pay(order_id)

    events = eventually(lambda: len(found := order_events(order_id)) >= 2 and found)
    assert {e.key().decode() for e in events} == {str(order_id)}
    assert len({e.partition() for e in events}) == 1
