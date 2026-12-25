"""Доступ к Kafka и RabbitMQ снаружи, как у обычного тестировщика."""
import json
import os
import time
import uuid
from urllib.parse import quote

import requests
from confluent_kafka import Consumer, Producer, TopicPartition

KAFKA = os.environ.get("KAFKA_BOOTSTRAP", "localhost:9092")
RABBIT = os.environ.get("RABBIT_API", "http://localhost:15672/api")
DELIVERY = os.environ.get("DELIVERY_URL", "http://localhost:8082") + "/api/v1"

rabbit_http = requests.Session()
rabbit_http.auth = ("qa", "qa")


def eventually(check, timeout=8):
    """Повторяет проверку, пока она не вернёт непустой результат."""
    deadline = time.time() + timeout
    while True:
        result = check()
        if result:
            return result
        assert time.time() < deadline, "Не дождались"
        time.sleep(0.2)


def kafka_send(topic, value, key=None):
    producer = Producer({"bootstrap.servers": KAFKA})
    producer.produce(topic, value if isinstance(value, str) else json.dumps(value), key=key)
    assert producer.flush(10) == 0


def kafka_read(topic):
    """Все сообщения топика с начала."""
    consumer = Consumer({"bootstrap.servers": KAFKA, "group.id": f"e2e-{uuid.uuid4()}", "enable.auto.commit": False})
    try:
        messages = []
        for partition in consumer.list_topics(topic, 10).topics[topic].partitions:
            low, high = consumer.get_watermark_offsets(TopicPartition(topic, partition), 10)
            if low == high:
                continue
            consumer.assign([TopicPartition(topic, partition, low)])
            while True:
                message = consumer.poll(5)
                assert message is not None and message.error() is None
                messages.append(message)
                if message.offset() >= high - 1:
                    break
        return messages
    finally:
        consumer.close()


def order_events(order_id):
    events = [m for m in kafka_read("shop.orders") if json.loads(m.value())["order"]["id"] == order_id]
    return sorted(events, key=lambda m: json.loads(m.value())["sequence"])


def headers(message):
    return {name: value.decode() for name, value in message.headers() or []}


def rabbit_publish(exchange, routing_key, body):
    payload = body if isinstance(body, str) else json.dumps(body)
    response = rabbit_http.post(f"{RABBIT}/exchanges/%2F/{exchange}/publish", json={
        "routing_key": routing_key, "payload": payload, "payload_encoding": "string", "properties": {},
    })
    assert response.ok, response.text
    return response.json()["routed"]


def rabbit_take(queue):
    """Забирает одно сообщение из очереди или возвращает None."""
    response = rabbit_http.post(f"{RABBIT}/queues/%2F/{quote(queue)}/get", json={
        "count": 1, "ackmode": "ack_requeue_false", "encoding": "auto",
    })
    assert response.ok, response.text
    return next(iter(response.json()), None)


def delivery_status(order_id):
    response = requests.get(f"{DELIVERY}/deliveries/{order_id}")
    return response.json()["status"] if response.ok else None


def notifications(**params):
    return requests.get(f"{DELIVERY}/notifications", params=params).json()
