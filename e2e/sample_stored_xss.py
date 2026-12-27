"""Пример чужого автотеста для задания graffiti. Запускается из test_security.py через TestLab."""
import uuid

import requests

from stand import API, SHOP, Shopper


def test_review_is_shown_as_text():
    mark = uuid.uuid4().hex
    review = {"rating": 1, "text": f"<script>{mark}</script>"}
    assert Shopper().post(f"{API}/products/3/reviews", json=review).status_code == 201

    page = requests.get(f"{SHOP}/storefront/products/3").text
    assert mark in page
    assert f"<script>{mark}" not in page
