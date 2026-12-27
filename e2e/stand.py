"""Общие помощники: тренажёр, покупатель, запуск TestLab."""
import os
import subprocess
import time
import uuid
from pathlib import Path

import pytest
import requests

WEB = os.environ.get("WEB_URL", "http://localhost:3000")
SHOP = os.environ.get("SHOP_URL", "http://localhost:8080")
API = f"{SHOP}/api/v1"
ROOT = Path(__file__).resolve().parent.parent


def trainer(method, path, **kwargs):
    response = requests.request(method, f"{WEB}/api{path}", timeout=30, **kwargs)
    assert response.ok, f"{method} {path}: {response.status_code} {response.text}"
    return response


class Shopper(requests.Session):
    """Покупатель с токеном."""

    def __init__(self, email=None):
        super().__init__()
        if email is None:
            email = f"{uuid.uuid4()}@qa.local"
            body = {"email": email, "password": "Password1", "name": "E2E"}
            assert requests.post(f"{API}/auth/register", json=body).status_code == 201
        login = requests.post(f"{API}/auth/login", json={"email": email, "password": "Password1"})
        assert login.status_code == 200, login.text
        self.refresh_token = login.json()["refreshToken"]
        self.headers["Authorization"] = f"Bearer {login.json()['accessToken']}"

    def add(self, product_id, quantity=1):
        return self.post(f"{API}/cart/items", json={"productId": product_id, "quantity": quantity})

    def order(self, **headers):
        return self.post(f"{API}/orders", json={"address": "Москва"}, headers=headers)

    def pay(self, order_id, card="4242424242424242"):
        return self.post(f"{API}/orders/{order_id}/payment", json={"cardNumber": card})


def start(challenge_id):
    view = trainer("POST", f"/challenges/{challenge_id}/start").json()
    assert view["summary"]["active"]
    assert view["breakdown"] is None


def answer(challenge_id, value):
    return trainer("POST", f"/challenges/{challenge_id}/answer", json={"answer": value}).json()["correct"]


def status(challenge_id):
    return trainer("GET", f"/challenges/{challenge_id}").json()["summary"]["status"]


def wait_solved(challenge_id):
    deadline = time.time() + 5
    while time.time() < deadline:
        if status(challenge_id) == "SOLVED":
            return
        time.sleep(0.2)
    pytest.fail(f"Тренажёр не засчитал {challenge_id}")


def run_lab(*arguments, timeout=120):
    command = ["java", str(ROOT / "tools/TestLab.java"), "--trainer", WEB, *arguments]
    return subprocess.run(command, cwd=ROOT / "e2e", capture_output=True, text=True, timeout=timeout)
