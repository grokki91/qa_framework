"""SSE и WebSocket глазами обычного тестировщика."""
import json
import uuid

import requests
from websockets.sync.client import connect

from stand import API, SHOP

TIMEOUT = 5


def order_stream(session, order_id, last_event_id=None):
    """Выдаёт пары «id события, тело». Тишина дольше предела — ошибка, а не вечное ожидание."""
    headers = {"Accept": "text/event-stream"} | ({"Last-Event-ID": last_event_id} if last_event_id is not None else {})
    with session.get(f"{API}/orders/{order_id}/events", headers=headers, stream=True, timeout=TIMEOUT) as response:
        assert response.status_code == 200, response.status_code
        event_id = None
        for line in response.iter_lines(chunk_size=1, decode_unicode=True):
            if line.startswith("id:"):
                event_id = line[3:].strip()
            elif line.startswith("data:"):
                yield event_id, json.loads(line[5:])


def statuses(session, order_id, count, last_event_id=None):
    """Первые count статусов. Если событий меньше, вернёт сколько есть."""
    found = []
    try:
        for _, body in order_stream(session, order_id, last_event_id):
            found.append(body["status"])
            if len(found) == count:
                break
    except requests.exceptions.ConnectionError:
        pass  # сервер замолчал: проверять будут то, что пришло
    return found


class Chat:
    def __init__(self, shopper, order_id):
        self._socket = connect(SHOP.replace("http", "ws", 1) + "/chat")
        self._send(type="auth", token=shopper.headers["Authorization"].removeprefix("Bearer "))
        assert self.next()["type"] == "ready"
        self._send(type="join", orderId=order_id)
        assert self.next()["type"] == "joined"
        self._order_id = order_id

    def _send(self, **message):
        self._socket.send(json.dumps(message))

    def say(self, text, **extra):
        self._send(type="message", orderId=self._order_id, clientId=str(uuid.uuid4()), text=text, **extra)

    def next(self):
        return json.loads(self._socket.recv(timeout=TIMEOUT))

    def __enter__(self):
        return self

    def __exit__(self, *_):
        self._socket.close()
