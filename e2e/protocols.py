"""GraphQL, SOAP и gRPC глазами обычного тестировщика."""
import importlib
import os
import sys
import tempfile
import uuid
from pathlib import Path
from xml.etree import ElementTree

import grpc
import grpc_tools
import requests
from grpc_tools import protoc

from stand import ROOT, SHOP, Shopper

GRPC = os.environ.get("GRPC_TARGET", "localhost:9090")
BILLING = "{http://qa.polygon/billing/v1}"

# Клиент собирается из контракта при каждом запуске, поэтому не может от него отстать
_generated = tempfile.TemporaryDirectory()
_failed = protoc.main([
    "protoc", f"-I{ROOT / 'backend/shop/src/main/proto'}", f"-I{Path(grpc_tools.__file__).parent / '_proto'}",
    f"--python_out={_generated.name}", f"--grpc_python_out={_generated.name}", "warehouse.proto",
])
assert not _failed, "Контракт склада не собирается"
sys.path.insert(0, _generated.name)
pb = importlib.import_module("warehouse_pb2")
_stubs = importlib.import_module("warehouse_pb2_grpc")


def graphql(query, session=requests):
    response = session.post(f"{SHOP}/graphql", json={"query": query})
    assert response.status_code == 200, response.text
    return response.json()


def soap(session, payload):
    """Возвращает поля ответа и код ошибки: заполнено что-то одно."""
    envelope = (
        '<s:Envelope xmlns:s="http://schemas.xmlsoap.org/soap/envelope/" xmlns:b="http://qa.polygon/billing/v1">'
        f"<s:Body>{payload}</s:Body></s:Envelope>"
    )
    response = session.post(f"{SHOP}/ws", data=envelope.encode(), headers={"Content-Type": "text/xml; charset=utf-8"})
    root = ElementTree.fromstring(response.content)
    code = root.find(f".//{BILLING}ErrorDetail/{BILLING}code")
    if code is not None:
        return None, code.text
    (body,) = root.find("{http://schemas.xmlsoap.org/soap/envelope/}Body")
    return {field.tag.removeprefix(BILLING): field.text for field in body}, None


def refund(session, order_id, amount):
    return soap(session, (
        f"<b:RefundRequest><b:requestId>{uuid.uuid4()}</b:requestId><b:orderId>{order_id}</b:orderId>"
        f"<b:amount>{amount}</b:amount></b:RefundRequest>"
    ))


class Warehouse:
    """Склад от имени пользователя."""

    def __init__(self, email="support@qa.local"):
        self._metadata = [("authorization", Shopper(email).headers["Authorization"])]
        self._stub = _stubs.WarehouseStub(grpc.insecure_channel(GRPC))

    def _call(self, method, request):
        return getattr(self._stub, method)(request, metadata=self._metadata, timeout=10)

    def stock(self, sku):
        return self._call("GetStock", pb.GetStockRequest(sku=sku)).available

    def reserve(self, sku, quantity, ttl=0):
        reservation_id = str(uuid.uuid4())
        request = pb.ReserveRequest(reservation_id=reservation_id, sku=sku, quantity=quantity, ttl_seconds=ttl)
        self._call("Reserve", request)
        return reservation_id

    def release(self, reservation_id):
        return self._call("Release", pb.ReleaseRequest(reservation_id=reservation_id))

    def watch(self, sku):
        return self._call("WatchStock", pb.WatchStockRequest(sku=sku))
