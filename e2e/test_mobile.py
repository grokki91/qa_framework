"""Осторожно, спойлеры: решает задания раздела Android на подключённом эмуляторе.

Перед запуском: cd android && ./gradlew -Pspoilers installDebug installDebugAndroidTest
"""
import os
import shutil
import subprocess
import sys

import pytest

from stand import answer, run_lab, start, status, wait_solved


def device_connected():
    if not shutil.which("adb"):
        return False
    lines = subprocess.run(["adb", "devices"], capture_output=True, text=True).stdout.splitlines()
    return any(line.endswith("\tdevice") for line in lines)


# В CI эмулятор обязан быть: тихо пропущенные тесты выглядели бы как успех
pytestmark = pytest.mark.skipif(not os.environ.get("REQUIRE_DEVICE") and not device_connected(), reason="нет эмулятора")

APP_TESTS = [sys.executable, "run_on_device.py"]


def test_short_catalog():
    start("short-catalog")
    assert subprocess.run([*APP_TESTS, "Solutions#wholeCatalog"], cwd=os.path.dirname(__file__)).returncode == 1
    assert answer("short-catalog", "4")


def test_nervous_finger():
    start("nervous-finger")
    assert subprocess.run([*APP_TESTS, "Solutions#doubleTap"], cwd=os.path.dirname(__file__)).returncode == 1
    wait_solved("nervous-finger")


@pytest.mark.parametrize("challenge, solution", [
    ("turned-away", "rotation"),
    ("second-link", "secondLink"),
    ("subway-catalog", "offlineCatalog"),
    ("shared-phone", "nextUser"),
])
def test_autotest_challenges(challenge, solution):
    result = run_lab("--challenge", challenge, "--", *APP_TESTS, f"Solutions#{solution}", timeout=400)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"


def test_solutions_catch_every_fault():
    result = run_lab("--section", "mobile", "--verbose", "--", *APP_TESTS, timeout=1200)
    assert result.returncode == 0, result.stdout + result.stderr
