"""Пример чужого автотеста для задания sleepy-test. Запускается из test_flaky.py через TestLab."""
from brokers import eventually, notifications
from stand import API, Shopper


def test_letter_contains_total():
    me = Shopper()
    assert me.add(14).ok
    order = me.order().json()
    (letter,) = eventually(lambda: notifications(orderId=order["id"]), timeout=15)
    assert f"{order['total']:.2f}" in letter["text"]
