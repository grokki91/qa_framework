"""Осторожно, спойлеры: решает задания раздела «Нестабильные тесты» и проверяет, что без починки они не проходят."""
import os
import subprocess
import sys

import pytest

from stand import ROOT, WEB, run_lab, status

GRADLE = [str(ROOT / "flaky" / ("gradlew.bat" if os.name == "nt" else "gradlew")), "test", "--tests"]

CHALLENGES = [
    ("sleepy-test", "SleepyTest", "sample_letter.py", "при повторе"),
    ("crowded-stand", "CrowdedStandTest", "sample_pages.py", "при повторе"),
    ("chain-reaction", "ChainReactionTest", "sample_kopeck.py", "при повторе"),
    ("laptop-time", "LaptopTimeTest", "sample_time_zone.py", "при повторе"),
    ("lucky-retry", "LuckyRetryTest", "sample_last_item.py", "Выжили"),
]


@pytest.mark.parametrize("challenge, _, sample, __", CHALLENGES)
def test_fixed(challenge, _, sample, __):
    result = run_lab("--challenge", challenge, "--", sys.executable, "-m", "pytest", "-q", "--noconftest", sample)
    assert result.returncode == 0, result.stdout + result.stderr
    assert status(challenge) == "SOLVED"


@pytest.mark.parametrize("challenge, test_class, _, reason", CHALLENGES)
def test_not_fixed(challenge, test_class, _, reason):
    command = ["java", str(ROOT / "tools/TestLab.java"), "--trainer", WEB, "--challenge", challenge, "--", *GRADLE, test_class]
    result = subprocess.run(command, cwd=ROOT / "flaky", capture_output=True, text=True, timeout=300)
    assert result.returncode and reason in result.stdout, result.stdout + result.stderr
    assert status(challenge) != "SOLVED"

