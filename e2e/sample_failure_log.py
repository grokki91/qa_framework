"""Пример чужого автотеста для задания silent-night. Запускается из test_observability.py через TestLab."""
import uuid

from chaos import broken
from observability import log_lines
from stand import API, Shopper


def test_delivery_failure_is_logged():
    me, action = Shopper("buyer@qa.local"), str(uuid.uuid4())
    with broken("delivery"):
        assert not me.get(f"{API}/orders/3/tracking", headers={"X-Correlation-Id": action}).json()["deliveryAvailable"]
    assert [line for line in log_lines() if action in line and "WARN" in line and "order=3" in line]
