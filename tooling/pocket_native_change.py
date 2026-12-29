"""Use the reduced Flutter suite only for a complete Android release diff."""
import json
import re
import sys


def native_file(change):
    path = change["filename"]
    if change.get("previous_filename") or change["status"] not in ("added", "modified", "removed"):
        return False
    if path.startswith(("native/", "runtime/", "docs/", "sdk/plugin-kit/")) or path in {
        "RELEASE_NOTES.md", ".github/workflows/pocket.yml", "tooling/pocket_native_change.py",
        "tooling/test_pocket_native_change.py", "tooling/check_native_results.py",
        "tooling/test_check_native_results.py",
    }:
        return True
    # ARB edits regenerate shared Flutter strings, so run those widget tests too.
    if path not in ("app/pubspec.yaml", "app/lib/state/app_info.dart"):
        return False
    if change.get("additions") != 1 or change.get("deletions") != 1:
        return False
    lines = [line for line in change.get("patch", "").splitlines() if line.startswith(("+", "-"))]
    version = r"\d+\.\d+\.\d+\+\d+"
    pattern = ("version: " + version if path.endswith(".yaml") else
               r"  static const version = String\.fromEnvironment\('DSH_APP_VERSION', defaultValue: '" + version + r"'\);")
    return len(lines) == 2 and all(re.fullmatch(pattern, line[1:]) for line in lines)


def native_only(comparison):
    files = comparison.get("files") or []
    # The compare API truncates the file list at 300.
    return (comparison.get("status") == "ahead" and 0 < len(files) < 300
            and all(native_file(change) for change in files))


if __name__ == "__main__":
    sys.exit(0 if native_only(json.load(sys.stdin)) else 1)
