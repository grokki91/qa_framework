"""Пример чужого автотеста для задания optimistic-graph. Запускается из test_observability.py через TestLab."""
import uuid

from observability import metric
from stand import Shopper


def test_repeated_request_is_counted_once():
    me, key = Shopper(), {"Idempotency-Key": str(uuid.uuid4())}
    assert me.add(3).ok
    before = metric("shop_orders_total")
    assert [me.order(**key).status_code for _ in range(2)] == [201, 200]
    assert metric("shop_orders_total") - before == 1
