"""Пример чужого автотеста для задания money-in-transit. Запускается из test_realtime.py через TestLab."""
from protocols import soap
from stand import API, Shopper


def test_cancelled_order_is_refunded():
    me = Shopper()
    me.add(3)
    order = me.order().json()
    assert me.pay(order["id"]).ok
    assert me.post(f"{API}/orders/{order['id']}/cancel").ok

    request = f"<b:GetInvoiceRequest><b:orderId>{order['id']}</b:orderId></b:GetInvoiceRequest>"
    invoice, _ = soap(Shopper("support@qa.local"), request)
    assert invoice["refunded"] == invoice["total"]
