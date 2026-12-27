"""Toxiproxy и нагрузка глазами обычного тестировщика."""
import os
import statistics
import time
from concurrent.futures import ThreadPoolExecutor
from contextlib import contextmanager

import requests

TOXIPROXY = os.environ.get("TOXIPROXY_URL", "http://localhost:8474")


def _call(method, path, **body):
    response = requests.request(method, f"{TOXIPROXY}{path}", json=body or None, timeout=5)
    assert response.ok, response.text


@contextmanager
def broken(link):
    """Связи нет: соединения рвутся сразу."""
    _call("POST", f"/proxies/{link}", enabled=False)
    try:
        yield
    finally:
        _call("POST", "/reset")


@contextmanager
def slow(link, milliseconds):
    _call("POST", f"/proxies/{link}/toxics", type="latency", attributes={"latency": milliseconds})
    try:
        yield
    finally:
        _call("POST", "/reset")


def seconds(action):
    started = time.perf_counter()
    action()
    return time.perf_counter() - started


def median_seconds(action, times=9):
    return statistics.median(seconds(action) for _ in range(times))


def in_parallel(users, action):
    """Каждый из users виртуальных пользователей выполняет action(номер)."""
    with ThreadPoolExecutor(users) as pool:
        return list(pool.map(action, range(users)))
