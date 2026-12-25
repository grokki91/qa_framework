import pytest

from stand import trainer


@pytest.fixture(autouse=True)
def fresh_trainer():
    trainer("POST", "/challenges/reset-progress")
    trainer("POST", "/stand/clean")
    yield
    trainer("POST", "/stand/clean")
    trainer("POST", "/challenges/reset-progress")
