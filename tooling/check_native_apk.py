"""Inspect a native Android build before it can enter the signing job."""
import argparse
import hashlib
import json
from pathlib import Path
import re
import subprocess
import sys
from zipfile import ZIP_STORED, ZipFile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from check_apk_jni import REQUIRED_CLASSES, dex_classes
from pocket_release import ABI, AGENT_FILES, AGENT_HOST, PACKAGE, ROOT, require_native_archive, runtime

APP = "L" + PACKAGE.replace(".", "/") + "/"
NATIVE = {
    APP + path + ";" for path in (
        "MainActivity", "PocketApplication", "shell/NativeMainActivity", "shell/ChatHostModel",
        "shell/ShellShortcutActivity", "shell/ShellShortcutTileService", "shell/NativeShellBackgroundService",
        "runtime/RuntimeController", "runtime/DshService", "runtime/RuntimeInstaller",
        "files/DshDocumentsProvider", "phone/a11y/PhoneA11yService", "notify/TimerAlarm$Receiver",
        "tile/NewChatTileService", "PocketLauncherIcons", "ssh/SshConnector",
        "computer/ComputerAgentCarrier", "relay/RelayCarrier",
    )
}
FORBIDDEN = ("Lio/flutter/", "Lio/dart/", APP + "nativeui/", APP + "DshFlutterEngine",
             APP + "core/protocol/LegacyDart", APP + "runtime/RuntimePlugin", APP + "phone/PhonePlugin")


def verify_code(apk):
    require_native_archive(apk)
    defined = set()
    for name in apk.namelist():
        if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?\.dex", name):
            defined.update(dex_classes(apk.read(name)))
    forbidden = sorted(name for name in defined if name.startswith(FORBIDDEN))
    if forbidden:
        raise ValueError("Legacy Android classes: " + ", ".join(forbidden[:5]))
    missing = (NATIVE | REQUIRED_CLASSES) - defined
    if missing:
        raise ValueError("Missing native classes: " + ", ".join(sorted(missing)))


def verify_record(apk, name, record):
    if apk.getinfo(name).file_size != record["bytes"]:
        raise ValueError("Incorrect size: " + name)
    with apk.open(name) as stream:
        if hashlib.file_digest(stream, "sha256").hexdigest() != record["sha256"]:
            raise ValueError("Incorrect digest: " + name)


def verify_assets(apk):
    manifest = runtime(apk)
    for kind, layer in manifest["layers"].items():
        path = "assets/runtime/" + layer["asset"]
        if apk.getinfo(path).compress_type != ZIP_STORED:
            raise ValueError("Runtime asset must support openFd: " + path)
        if kind != "engine":  # runtime() already verifies the engine digest.
            verify_record(apk, path, layer)
    for name, record in manifest["jniLibs"].items():
        verify_record(apk, f"lib/{ABI}/{name}", record)
    for name in (
        f"lib/{ABI}/libtawcroot.so", f"lib/{ABI}/libonnxruntime.so",
        "assets/phone/skills.mjs", "assets/phone/skill_draft.md", "assets/alpha4/office/SKILL.md",
        "assets/licenses/THIRD_PARTY_NOTICES.md", "assets/licenses/LICENSE-ds-harness-remote",
        "assets/licenses/jsch/LICENSE.txt", "assets/licenses/jsch/LICENSE.jBCrypt.txt", "assets/licenses/jsch/LICENSE.JZlib.txt",
        "assets/licenses/webrtc-150.7871.04.md", f"lib/{ABI}/libjingle_peerconnection_so.so",
        "assets/pocket-github/gh", "assets/dsh-pocket-plugins.zip", "assets/guardian/dsh-pocket-guardian.zip",
        "assets/web/dsh_web_open.js", "assets/viewer.html", "assets/viewer.js", "assets/viewer.css",
        *(AGENT_HOST + name for name in AGENT_FILES),
        *("assets/" + path.relative_to(ROOT / "app/assets").as_posix()
          for path in (ROOT / "app/assets/engine/auth").rglob("*.mjs")),
    ):
        if apk.getinfo(name).file_size <= 0:
            raise ValueError("Empty native asset: " + name)
    vendor = "assets/agent-host/lib/vendor/agent-backends/"
    record = json.loads(apk.read(vendor + "manifest.json"))["files"]["agent-backends.mjs"]
    verify_record(apk, vendor + "agent-backends.mjs", record)


def verify_manifest(badging, release_number=None):
    version, number = re.search(r"^version: ([0-9.]+)\+(\d+)$",
                                (ROOT / "app/pubspec.yaml").read_text(), re.M).groups()
    lines = [line.strip() for line in badging.splitlines()]

    def field(*names):
        matches = [line.partition(":")[2].strip() for line in lines if line.partition(":")[0] in names]
        if len(matches) != 1:
            raise ValueError(f"Expected one {names[0]} field, found {len(matches)}")
        return matches[0]

    # Older aapt printed sdkVersion, while the build-tools aapt2 uses minSdkVersion.
    package = PACKAGE + ".nativecheck"
    if release_number is not None:
        if not 1 < release_number <= 2_100_000_000:
            raise ValueError("Invalid release build number")
        package, number = PACKAGE, release_number
    expected = {
        "package": f"name='{package}' versionCode='{number}' versionName='{version}'",
        "launchable-activity": f"name='{PACKAGE}.LauncherMist'",
    }
    for key, prefix in expected.items():
        actual = field(key)
        if not (actual + " ").startswith(prefix + " "):
            raise ValueError(f"Unexpected {key}: {actual}")
    for names, value in ((("minSdkVersion", "sdkVersion"), "26"), (("targetSdkVersion",), "28"),
                         (("native-code",), ABI)):
        actual = field(*names)
        if actual != f"'{value}'":
            raise ValueError(f"Unexpected {names[0]}: {actual}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk", type=Path)
    parser.add_argument("--aapt2", type=Path, required=True)
    parser.add_argument("--release-number", type=int)
    args = parser.parse_args()
    with ZipFile(args.apk) as archive:
        verify_code(archive)
        verify_assets(archive)
    verify_manifest(subprocess.check_output([args.aapt2, "dump", "badging", args.apk], encoding="utf-8"),
                    args.release_number)
    print("Verified native launcher, service classes, guest archives, JNI libraries and absence of Flutter/Dart")
