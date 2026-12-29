"""Пример чужого автотеста для задания crowded-stand. Запускается из test_flaky.py через TestLab."""
import requests

from stand import API


def ids(**params):
    return [product["id"] for product in requests.get(f"{API}/products", params=params).json()["content"]]


def test_pages_contain_every_product():
    assert [i for page in range(4) for i in ids(page=page, size=10)] == ids(size=100)
