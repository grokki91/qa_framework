"""Запускает уже установленные тесты приложения и завершается с кодом 1, если хоть один упал.

python run_on_device.py [Solutions#rotation]
"""
import subprocess
import sys

RUNNER = "qa.polygon.app.test/androidx.test.runner.AndroidJUnitRunner"
target = sys.argv[1] if len(sys.argv) > 1 else "Solutions"
subprocess.run(["adb", "shell", "pm", "clear", "qa.polygon.app"], check=True, stdout=subprocess.DEVNULL)
result = subprocess.run(
    ["adb", "shell", "am", "instrument", "-w", "-e", "class", f"'qa.polygon.app.{target}'", RUNNER],
    capture_output=True, text=True,
)
print(result.stdout, result.stderr)
# am instrument всегда завершается с кодом 0: успех видно только по тексту
sys.exit(0 if "\nOK (" in result.stdout else 1)
