"""Пример чужого автотеста для задания eternal-reserve. Запускается из test_protocols.py через TestLab."""
from brokers import eventually
from protocols import Warehouse


def test_expired_reservation_returns_stock():
    warehouse = Warehouse()
    before = warehouse.stock("EL-1003")
    warehouse.reserve("EL-1003", 5, ttl=1)
    eventually(lambda: warehouse.stock("EL-1003") == before, timeout=5)
