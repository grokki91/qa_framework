"""Пример чужого автотеста для задания polite-lie. Запускается из test_resilience.py через TestLab."""
import os
from pathlib import Path

# Pact отправляет статистику использования наружу, если его не попросить
os.environ["PACT_DO_NOT_TRACK"] = "true"

from pact import Verifier  # noqa: E402

from brokers import DELIVERY  # noqa: E402

CONTRACT = Path(__file__).resolve().parent.parent / "contracts/shop-delivery.pact.json"


def test_delivery_keeps_its_promise():
    # Подготовка не нужна: TestLab сбрасывает стенд перед каждым вариантом
    verifier = Verifier("delivery").add_transport(url=DELIVERY.removesuffix("/api/v1")).add_source(CONTRACT)
    verifier.state_handler(lambda *_, **__: None, teardown=False)
    verifier.verify()
