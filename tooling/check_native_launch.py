"""Cold-start the isolated app on the empty CI emulator. Never address a physical device."""
import os
import re
import subprocess
import sys
import time
from pathlib import Path
from xml.etree import ElementTree as ET

PACKAGE = "io.github.kouzakiumi.dsh_pocket.nativecheck.rootdev"
SERIAL = "emulator-5562"
UPGRADE_PREFS = b"""<?xml version="1.0" encoding="utf-8"?>
<map>
    <boolean name="flutter.onboarding_welcome_seen" value="true" />
    <boolean name="flutter.onboarding_official_channels_seen" value="true" />
    <string name="flutter.app_language">zh</string>
</map>
"""


def adb(*args, data=None):
    return subprocess.check_output(["adb", "-s", SERIAL, *args], input=data, timeout=90)


def shell(*args):
    return adb("shell", *args).decode().strip()


def guard(badging, qemu, installed):
    if os.environ.get("GITHUB_ACTIONS") != "true" or qemu != "1":
        raise RuntimeError("Only runs on a disposable CI emulator")
    if not badging.startswith(f"package: name='{PACKAGE}' ") or installed:
        raise RuntimeError("Expected a clean install of the isolated debug variant")


def find_label(xml, expected):
    for node in ET.fromstring(xml).iter("node"):
        if node.get("package") != PACKAGE or node.get("text") not in expected:
            continue
        bounds = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", node.get("bounds", ""))
        if bounds:
            x, y, right, bottom = map(int, bounds.groups())
            if right > x and bottom > y:
                return str((x + right) // 2), str((y + bottom) // 2)
    return None


def wait_for(name, *labels):
    out = Path(os.environ["RUNNER_TEMP"], "launch")
    out.mkdir(exist_ok=True)
    deadline = time.monotonic() + 75
    while time.monotonic() < deadline:
        time.sleep(1)
        try:
            remote = "/sdcard/" + name + ".xml"
            shell("uiautomator", "dump", remote)
            target = find_label(adb("exec-out", "cat", remote), labels)
        except (ET.ParseError, subprocess.CalledProcessError):
            continue
        if target:
            (out / (name + ".png")).write_bytes(adb("exec-out", "screencap", "-p"))
            print(f"Observed {name} in {PACKAGE}", flush=True)
            return target
    (out / "failure.png").write_bytes(adb("exec-out", "screencap", "-p"))
    raise RuntimeError(f"Missing {name} in the actual launcher activity")


def launch():
    # Home queries MAIN/LAUNCHER (without MATCH_DEFAULT_ONLY), then launches
    # the returned component explicitly. An implicit "am start -p" requires
    # CATEGORY_DEFAULT and fails for a launcher-only activity-alias.
    intent = ("-a", "android.intent.action.MAIN", "-c", "android.intent.category.LAUNCHER")
    matches = shell("cmd", "package", "query-activities", "--components", *intent, "-p", PACKAGE)
    alias = f"{PACKAGE}/io.github.kouzakiumi.dsh_pocket.LauncherMist"
    if matches.splitlines() != [alias]:
        raise RuntimeError(f"Expected the one fresh launcher alias, got {matches!r}")
    result = shell("am", "start", "-W", *intent, "-n", alias)
    if "Status: ok" not in result:
        raise RuntimeError(result)


def main(apk, aapt):
    badging = subprocess.check_output([aapt, "dump", "badging", apk], text=True)
    guard(badging, shell("getprop", "ro.kernel.qemu"), shell("pm", "list", "packages", PACKAGE))
    shell("input", "keyevent", "KEYCODE_WAKEUP")
    shell("wm", "dismiss-keyguard")
    shell("cmd", "connectivity", "airplane-mode", "enable")
    adb("install", apk)
    try:
        check_first_run()
    except Exception:
        # Restrict diagnostics to this synthetic CI device after guard() succeeded.
        try:
            crash = shell("logcat", "-d", "-b", "crash", "-t", "80")
            for line in crash.splitlines():
                if any(marker in line for marker in ("FATAL EXCEPTION", "Caused by:", "at io.github.kouzakiumi")):
                    print(line[:400], file=sys.stderr)
        except subprocess.SubprocessError:
            pass
        raise


def check_first_run():
    launch()
    point = wait_for("welcome", "Start", "开始")
    shell("input", "tap", *point)
    channels = ("Get DSH Pocket", "获取 DSH Pocket")
    wait_for("channels", *channels)
    shell("am", "force-stop", PACKAGE)
    launch()
    wait_for("reopen", *channels)
    shell("am", "force-stop", PACKAGE)
    # This fixture contains no account, credential or runtime. Stop at the local/remote choice.
    adb("shell", "run-as", PACKAGE, "sh", "-c",
        "'cat > shared_prefs/FlutterSharedPreferences.xml'", data=UPGRADE_PREFS)
    launch()
    wait_for("flutter-preferences", "DSH 在哪里运行？")


if __name__ == "__main__":
    main(*sys.argv[1:])
