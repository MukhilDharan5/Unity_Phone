#!/usr/bin/env python3
"""Install and exercise the delivered dialer on an explicitly selected, disposable emulator."""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import subprocess
import time
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
PACKAGE = "org.unityconnect.phone"


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True, help="An emulator-NNNN serial; physical phones are refused")
    parser.add_argument("--adb", default="adb")
    args = parser.parse_args()
    if not re.fullmatch(r"emulator-\d+", args.serial):
        parser.error("This test changes roles/permissions and is restricted to disposable emulators.")

    def adb(*command, binary=False):
        result = subprocess.run([args.adb, "-s", args.serial, *command], check=True, capture_output=True, timeout=30)
        return result.stdout if binary else result.stdout.decode().strip()

    def wait_for(probe, description, seconds=30):
        deadline = time.monotonic() + seconds
        while time.monotonic() < deadline:
            result = probe()
            if result:
                return result
            time.sleep(0.5)
        raise AssertionError(f"Timed out: {description}")

    def ui():
        adb("shell", "uiautomator", "dump", "/sdcard/unity-phone-smoke.xml")
        return ET.fromstring(adb("shell", "cat", "/sdcard/unity-phone-smoke.xml"))

    def text_visible(value):
        return any(node.get("text") == value or node.get("content-desc") == value for node in ui().iter("node"))

    def click_text(value):
        node = None
        width, height = map(int, re.findall(r"(\d+)x(\d+)", adb("shell", "wm", "size"))[-1])
        for _ in range(6):
            node = next((node for node in ui().iter("node") if node.get("text") == value or node.get("content-desc") == value), None)
            if node is not None:
                break
            adb("shell", "input", "swipe", str(width // 2), str(height * 3 // 4), str(width // 2), str(height // 4), "300")
        assert node is not None, f"Control not found after scrolling: {value}"
        left, top, right, bottom = map(int, re.findall(r"\d+", node.attrib["bounds"]))
        adb("shell", "input", "tap", str((left + right) // 2), str((top + bottom) // 2))

    def active_call():
        return any(node.get("package") == PACKAGE and re.fullmatch(r"\d+:\d{2}(?: · .*)?", node.get("text", "")) for node in ui().iter("node"))

    def call_states():
        # The emulator console can retain stale modem state after an Android answer.
        # Inspect only Telecom's current calls, excluding its historical event log.
        dump = adb("shell", "dumpsys", "telecom")
        calls = dump.split("  mCalls:", 1)[1].split("  mCallAudioManager:", 1)[0]
        return re.findall(r"state=([A-Z_]+)", calls)

    def screenshot(name):
        path = ROOT / "docs/screenshots" / name
        path.write_bytes(adb("exec-out", "screencap", "-p", binary=True))

    assert adb("shell", "getprop", "ro.kernel.qemu") == "1", "The selected target must be an emulator"
    assert not adb("emu", "gsm", "list").replace("OK", "").strip(), "Use an emulator with no existing calls"
    assert not call_states(), "Use an emulator with no existing Telecom calls"
    print(adb("install", "-r", str(ROOT / "dist/Unity-Phone-1.0.1-debug.apk")))
    adb("shell", "cmd", "role", "add-role-holder", "--user", "0", "android.app.role.DIALER", PACKAGE)
    for permission in ("CALL_PHONE", "READ_PHONE_STATE", "READ_CONTACTS", "WRITE_CONTACTS", "READ_CALL_LOG", "WRITE_CALL_LOG", "POST_NOTIFICATIONS"):
        adb("shell", "pm", "grant", PACKAGE, "android.permission." + permission)
    adb("shell", "input", "keyevent", "KEYCODE_WAKEUP")
    adb("shell", "wm", "dismiss-keyguard")
    adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.ui.MainActivity", "-a", "android.intent.action.DIAL", "-d", "tel:%2B15550101")
    wait_for(lambda: text_visible("+15550101"), "tel intent keypad")
    screenshot("emulator-keypad.png")
    # Emulator console creates simulated cellular calls; no real number is dialed.
    try:
        adb("shell", "input", "keyevent", "KEYCODE_SLEEP")
        adb("emu", "gsm", "call", "15550199")
        wait_for(lambda: text_visible("Answer"), "incoming call UI")
        screenshot("emulator-incoming.png")
        click_text("Answer")
        wait_for(active_call, "answered Telecom call timer")
        assert not text_visible("Enable call notifications in Settings"), "Ongoing notification failed"
        assert "ACTIVE" in call_states(), "Telecom must confirm the answered call"
        screenshot("emulator-active.png")
        click_text("End call")
        wait_for(lambda: not call_states(), "call disconnection")
        wait_for(lambda: text_visible("No active calls"), "removed call UI")
        # Check placing a call through the app's actual Telecom path as well.
        adb("shell", "am", "start", "-W", "-n", PACKAGE + "/.ui.MainActivity", "-a", "android.intent.action.DIAL", "-d", "tel:15550101")
        wait_for(lambda: text_visible("15550101"), "outgoing keypad")
        click_text("Call")
        wait_for(lambda: any(state in {"CONNECTING", "DIALING", "ACTIVE"} for state in call_states()), "outgoing Telecom call")
        click_text("End call")
        wait_for(lambda: not call_states(), "outgoing disconnection")
    finally:
        for number in ("15550199", "15550101"):
            subprocess.run([args.adb, "-s", args.serial, "emu", "gsm", "cancel", number], capture_output=True, timeout=10)
    report = {"executedAt": datetime.now(timezone.utc).isoformat(), "api": adb("shell", "getprop", "ro.build.version.sdk"),
              "result": "passed", "checks": ["install", "default dialer role", "permissions", "tel intent", "incoming presentation", "answer", "active controls and notification", "disconnect and remove", "outgoing place/end"],
              "limitations": "Simulated emulator calls; physical SIM, carrier, Samsung, Bluetooth and paired-computer acceptance remain pending."}
    (ROOT / "docs/emulator-validation.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report, indent=2))


if __name__ == "__main__":
    main()
