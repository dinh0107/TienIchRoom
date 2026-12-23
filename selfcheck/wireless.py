"""Run on a paired test emulator with wireless debugging enabled and no Shizuku."""
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

serial = sys.argv[1]


def adb(*args):
    return subprocess.check_output(["adb", "-s", serial, *args], text=True, timeout=15).strip()


def expect(view, text):
    for _ in range(4):
        xml = adb("exec-out", "uiautomator", "dump", "/dev/tty")
        root = ET.fromstring(xml[:xml.index("</hierarchy>") + len("</hierarchy>")])
        node = root.find(f'.//node[@resource-id="vn.romfix.app:id/{view}"]')
        if node is not None and node.get("text") == text:
            return
        time.sleep(0.5)
    raise AssertionError(f"Expected {view} to show {text}")


if not serial.startswith("emulator-") or adb("shell", "getprop", "ro.kernel.qemu") != "1":
    raise SystemExit("Requires a disposable emulator")
if adb("shell", "settings", "get", "global", "adb_wifi_enabled") != "1":
    raise SystemExit("Enable wireless debugging on the emulator first")

adb("shell", "am", "start", "-W", "-n", "vn.romfix.app/.MainActivity")
expect("status", "Đã kết nối")
try:
    adb("shell", "settings", "put", "global", "adb_wifi_enabled", "0")
    expect("setup_dev_status", "Đang bật")
    expect("setup_adb_status", "Đã ghép đôi")
finally:
    adb("shell", "settings", "put", "global", "adb_wifi_enabled", "1")
expect("status", "Đã kết nối")
print("Wireless disconnect and reconnect OK")
