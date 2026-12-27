"""Пример чужого автотеста для задания party-line. Запускается из test_realtime.py через TestLab."""
from realtime import Chat
from stand import Shopper


def test_other_chat_is_silent():
    with Chat(Shopper("buyer@qa.local"), 3) as buyer, Chat(Shopper("anna@qa.local"), 2) as anna:
        anna.say("секрет")
        assert anna.next()["message"]["text"] == "секрет"
        buyer.say("маркер")
        assert buyer.next()["message"]["text"] == "маркер"
