"""Пример чужого автотеста для задания second-thief. Запускается из test_security.py через TestLab."""
import requests

from stand import API, Shopper


def test_password_change_ends_other_sessions():
    owner = Shopper()
    email = owner.get(f"{API}/users/me").json()["email"]
    thief = Shopper(email)

    change = owner.post(f"{API}/users/me/password", json={"currentPassword": "Password1", "newPassword": "Password2"})
    assert change.status_code == 204
    assert requests.post(f"{API}/auth/refresh", json={"refreshToken": thief.refresh_token}).status_code == 401
