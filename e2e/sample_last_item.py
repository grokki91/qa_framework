"""Пример чужого автотеста для задания lucky-retry. Запускается из test_flaky.py через TestLab."""
import uuid
from concurrent.futures import ThreadPoolExecutor

from stand import API, Shopper


def test_last_item_is_sold_once():
    item = {"sku": str(uuid.uuid4()), "name": "Последний", "category": "limited", "price": 100, "stock": 1}
    created = Shopper("admin@qa.local").post(f"{API}/products", json=item)
    assert created.status_code == 201, created.text
    shoppers = [Shopper() for _ in range(5)]
    assert all(shopper.add(created.json()["id"]).ok for shopper in shoppers)
    with ThreadPoolExecutor(5) as pool:
        codes = [response.status_code for response in pool.map(Shopper.order, shoppers)]
    assert codes.count(201) == 1, codes
