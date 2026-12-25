"""Fail CI if an Android runner silently discovered no tests in a required module."""
import sys
from pathlib import Path
from xml.etree import ElementTree

NATIVE = Path(__file__).resolve().parents[1] / "native"
SUITES = {
    "unit": ("test-results/testDebugUnitTest", {
        "core-protocol": ("SessionTransportTest", "Carrier"),
        "core-platform": ("L10nRulesTest", "PrefsStore"),
        "core-design": ("Theme",),
        "smoke": ("NativeMainActivityTest",),
    }),
    "device": ("outputs/androidTest-results/connected", {
        "core-design": ("design.",),
        "core-platform": ("PrefsStore",),
        "smoke": ("NativeShellDeviceTest",),
    }),
}


def verify(suite):
    directory, modules = SUITES[suite]
    missing = []
    for module, required in modules.items():
        reports = NATIVE / module / "build" / directory
        passed = set()
        for report in reports.rglob("*.xml"):
            for case in ElementTree.parse(report).iter("testcase"):
                if all(case.find(tag) is None for tag in ("skipped", "failure", "error")):
                    passed.add(case.get("classname", ""))
        missing.extend(f"{module}/{name}" for name in required if not any(name in cls for cls in passed))
    if missing:
        sys.exit("Missing successful test results for " + ", ".join(missing))


if __name__ == "__main__":
    verify(sys.argv[1])
