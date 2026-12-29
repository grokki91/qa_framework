"""Метрики и логи глазами обычного тестировщика."""
import os

import requests

from stand import SHOP

DELIVERY = os.environ.get("DELIVERY_URL", "http://localhost:8082")


def series(name, service=SHOP):
    """Временные ряды метрики: {строка с метками: значение}."""
    lines = requests.get(f"{service}/actuator/prometheus").text.splitlines()
    found = (line.rsplit(" ", 1) for line in lines if line.startswith((f"{name} ", f"{name}{{")))
    return {labels: float(number) for labels, number in found}


def metric(name, service=SHOP):
    return sum(series(name, service).values())


def log_lines(service=SHOP):
    response = requests.get(f"{service}/actuator/logfile")
    assert response.ok, response.status_code
    response.encoding = "utf-8"
    return response.text.splitlines()
