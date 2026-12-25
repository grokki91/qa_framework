"""Пример чужого автотеста для задания lost-kopeck. Запускается из test_stage1.py через TestLab."""
import os
import uuid
from decimal import Decimal

import requests

API = os.environ.get("SHOP_URL", "http://localhost:8080") + "/api/v1"


def test_discount_is_rounded_half_up():
    user = {"email": f"{uuid.uuid4()}@qa.local", "password": "Password1", "name": "Копейка"}
    assert requests.post(f"{API}/auth/register", json=user).status_code == 201
    token = requests.post(f"{API}/auth/login", json=user).json()["accessToken"]
    headers = {"Authorization": f"Bearer {token}"}

    requests.post(f"{API}/cart/items", json={"productId": 18, "quantity": 1}, headers=headers)
    cart = requests.put(f"{API}/cart/coupon", json={"code": "WELCOME10"}, headers=headers)

    assert cart.json(parse_float=Decimal)["discount"] == Decimal("10.00")
