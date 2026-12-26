"""Пример чужого автотеста для задания hundred-queries. Запускается из test_protocols.py через TestLab."""
from protocols import graphql


def test_query_count_does_not_depend_on_list_size():
    small, large = (
        graphql("{ products(first: %d) { nodes { reviews { text } } } }" % first)["extensions"]["dbQueries"] for first in (2, 20)
    )
    assert small == large
