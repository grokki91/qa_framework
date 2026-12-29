"""База магазина глазами обычного тестировщика."""
import os

import psycopg

from stand import API, Shopper

DATABASE = os.environ.get("DATABASE_URL", "postgresql://shop:shop@localhost:5433/shop")


def rows(query, *parameters):
    with psycopg.connect(DATABASE) as connection:
        return connection.execute(query, parameters).fetchall()


def value(query, *parameters):
    return rows(query, *parameters)[0][0]


def migrate(admin=None):
    response = (admin or Shopper("admin@qa.local")).post(f"{API}/admin/archive/migration")
    assert response.status_code == 200, response.text
    return response.json()["archived"]
