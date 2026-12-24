"""Use a disposable emulator with swipe lock, Android 16+ or Focus protocol 3, all apps selected and guard muted."""
import subprocess
import sys
import time

serial = sys.argv[1]


def shell(command):
    return subprocess.check_output(["adb", "-s", serial, "shell", command], text=True, timeout=15)


def sleep_screen():
    shell("input keyevent KEYCODE_SLEEP")
    for _ in range(20):
        if "mWakefulness=Asleep" in shell("dumpsys power"):
            return
        time.sleep(0.1)
    raise AssertionError("Emulator did not go to sleep")


def island_count():
    notes = shell("cmd notification list")
    native = notes.count("|vn.romfix.app|9|")
    floating = shell("dumpsys window windows").count(" u0 Đảo thông báo}:")
    assert not floating, "Unexpected custom island overlay"
    return notes, native


def expect(stage, visible, tag="island-test", expect_original=True):
    time.sleep(0.7)
    notes, count = island_count()
    if expect_original:
        assert f"|{tag}|" in notes, stage + ": missing original"
    assert "|vn.romfix.app|7|" not in notes, stage + ": guard notice visible (TC06)"
    assert count == int(visible), f"{stage}: expected island count {int(visible)}, got {count}"


if not serial.startswith("emulator-") or shell("getprop ro.kernel.qemu").strip() != "1":
    raise SystemExit("Requires a disposable emulator")
if int(shell("getprop ro.build.version.sdk")) < 36:
    focus = shell("settings get system notification_focus_protocol").strip()
    if not focus.isdigit() or int(focus) < 3:
        raise SystemExit("Requires Android 16+ or Focus protocol 3")

try:
    # TC01 & TC06: unlocked screen shows island and guard channel stays muted
    shell("cmd notification post -t Demo island-test Before")
    expect("TC01 unlocked", True)

    # TC02: screen off hides island
    sleep_screen()
    expect("TC02 screen off", False)

    # TC03: swipe lock keeps island hidden on new notification
    shell("input keyevent KEYCODE_WAKEUP")
    time.sleep(1)
    assert "showing=true" in shell("dumpsys window policy"), "Enable swipe lock"
    shell("cmd notification post -t Demo island-test Locked")
    expect("TC03 swipe lock", False)

    # TC04: unlocking does not replay old notification
    shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
    expect("TC04 no replay after unlock", False)

    # TC05: new notification after unlock shows island
    shell("cmd notification post -t Demo island-test After")
    expect("TC05 new after unlock", True)

    # TC07: burst of distinct notifications keeps exactly one island
    shell("cmd notification post -t Demo island-b1 First")
    shell("cmd notification post -t Demo island-b2 Second")
    shell("cmd notification post -t Demo island-b3 Third")
    expect("TC07 burst", True, tag="island-b3")

    # TC08: updating same notification tag does not duplicate island
    shell("cmd notification post -t Demo island-b3 Updated")
    expect("TC08 same-id update", True, tag="island-b3")

    # TC09: canceling active notification hides island
    key = next(k for k in shell("cmd notification list").splitlines() if "|com.android.shell|2020|island-b3|" in k)
    shell(f"cmd notification snooze --for 60000 '{key}'")
    expect("TC09 cancel", False, expect_original=False)

    # TC10: notification while screen is off does not replay when woken & unlocked
    sleep_screen()
    shell("cmd notification post -t Demo island-off OffScreen")
    expect("TC10 posted while screen off", False, tag="island-off")
    shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")
    expect("TC10 no replay after wake+unlock", False, tag="island-off")

    # TC11: receive a fresh notification in the background with developer options off.
    shell("input keyevent KEYCODE_HOME")
    developer = shell("settings get global development_settings_enabled").strip()
    assert developer in ("0", "1", "null")
    try:
        shell("settings put global development_settings_enabled 0")
        time.sleep(1)
        assert shell("settings get global development_settings_enabled").strip() == "0"
        shell("cmd notification post -t Demo island-final Normal")
        expect("TC11 developer options off", True, tag="island-final")
    finally:
        if developer == "null":
            shell("settings delete global development_settings_enabled")
        else:
            shell(f"settings put global development_settings_enabled {developer}")
finally:
    # TC12: always restore emulator to awake + unlocked state
    shell("input keyevent KEYCODE_WAKEUP; wm dismiss-keyguard")

print("TC01-TC12 Island selfcheck OK")
