"""Пример чужого автотеста для задания domino. Запускается из test_resilience.py через TestLab."""
import time
from concurrent.futures import ThreadPoolExecutor

import requests

from chaos import seconds, slow
from stand import API, Shopper


def test_slow_delivery_does_not_stop_catalog():
    me = Shopper("buyer@qa.local")

    def track(_):
        for _ in range(3):
            requests.get(f"{API}/orders/3/tracking", headers=me.headers, timeout=60)

    with slow("delivery", 5000), ThreadPoolExecutor(40) as pool:
        waiting = pool.map(track, range(40))
        time.sleep(0.5)
        times = [seconds(lambda: requests.get(f"{API}/products", timeout=60)) for _ in range(3)]
        list(waiting)
    assert max(times) < 0.5, times
