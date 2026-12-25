"""Осторожно, спойлеры: решает задания раздела «SOAP, gRPC и GraphQL»."""
import re
import sys

import grpc
import pytest
import requests

from protocols import Warehouse, graphql, refund, soap
from stand import API, SHOP, Shopper, answer, run_lab, start, status, wait_solved


# --- исправная версия ----------------------------------------------------------

def test_every_protocol_sees_the_same_order():
    me = Shopper("buyer@qa.local")
    assert not graphql("mutation { addToCart(productId: 3, quantity: 2) { total } }", me).get("errors")
    order = graphql('mutation { placeOrder(address: "Москва") { id total } }', me)["data"]["placeOrder"]
    assert me.get(f"{API}/orders/{order['id']}").json()["total"] == order["total"] == 3980

    invoice, _ = soap(Shopper("support@qa.local"), f"<b:GetInvoiceRequest><b:orderId>{order['id']}</b:orderId></b:GetInvoiceRequest>")
    assert (invoice["total"], invoice["vat"]) == ("3980.00", "663.33")
    assert Warehouse().stock("EL-1003") == requests.get(f"{API}/products/3").json()["stock"] == 58


def test_contracts_are_published():
    assert "GetInvoice" in requests.get(f"{SHOP}/ws/billing.wsdl").text
    assert requests.get(f"{SHOP}/graphiql").ok


# --- задания -------------------------------------------------------------------

def test_endless_refund():
    start("endless-refund")
    support = Shopper("support@qa.local")
    assert refund(support, 2, "5000.00")[1] == "REFUND_EXCEEDS_TOTAL"
    assert refund(support, 2, "3000.00")[0]
    assert refund(support, 2, "3000.00")[0]["remaining"] == "-1010.00"
    wait_solved("endless-refund")


def test_missing_mug():
    start("missing-mug")

    def skus(first):
        after = ""
        while True:
            query = "{ products(sort: PRICE, first: %d%s) { nodes { sku } pageInfo { hasNextPage endCursor } } }" % (first, after)
            page = graphql(query)["data"]["products"]
            yield from (node["sku"] for node in page["nodes"])
            if not page["pageInfo"]["hasNextPage"]:
                return
            after = f', after: "{page["pageInfo"]["endCursor"]}"'

    (lost,) = set(skus(50)) - set(skus(5))
    assert answer("missing-mug", lost)


def test_friend_of_friend():
    start("friend-of-friend")
    leak = graphql("{ product(id: 1) { reviews { author { orders { comment } } } } }")
    assert answer("friend-of-friend", re.search(r"QA\{.+?}", str(leak)).group())


def test_bottomless_query():
    start("bottomless-query")
    query = "{ product(id: 14) { " + "reviews { product { " * 4 + "sku" + " } }" * 4 + " } }"
    assert not graphql(query).get("errors")
    wait_solved("bottomless-query")


def test_stock_from_nowhere():
    start("stock-from-nowhere")
    warehouse = Warehouse()
    before = warehouse.stock("EL-1003")
    reservation = warehouse.reserve("EL-1003", 5)
    warehouse.release(reservation)
    warehouse.release(reservation)
    assert warehouse.stock("EL-1003") == before + 5
    wait_solved("stock-from-nowhere")


def test_open_stream():
    start("open-stream")
    buyer = Warehouse("buyer@qa.local")
    with pytest.raises(grpc.RpcError) as refusal:
        buyer.stock("EL-1003")
    assert refusal.value.code() == grpc.StatusCode.PERMISSION_DENIED
    assert "QA{" not in next(Warehouse().watch("EL-1003")).location, "сотрудник не должен решать задание своим паролем"
    location = next(buyer.watch("EL-1003")).location
    assert answer("open-stream", re.search(r"QA\{.+?}", location).group())


@pytest.mark.parametrize("challenge, sample", [
    ("hundred-queries", "sample_n_plus_one.py"),
    ("eternal-reserve", "sample_reserve_ttl.py"),
])
def test_autotest_challenges(challenge, sample):
    result = run_lab("--challenge", challenge, "--", sys.executable, "-m", "pytest", "-q", "--noconftest", sample)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"
