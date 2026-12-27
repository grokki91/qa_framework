"""Пример чужого автотеста для задания tired-shop. Запускается из test_resilience.py через TestLab."""
import requests

from chaos import in_parallel, median_seconds
from stand import API


def test_catalog_does_not_get_tired():
    def search():
        assert requests.get(f"{API}/products").ok

    for _ in range(10):
        search()
    before = median_seconds(search)
    in_parallel(10, lambda _: [search() for _ in range(30)])
    assert median_seconds(search) - before < 0.15
