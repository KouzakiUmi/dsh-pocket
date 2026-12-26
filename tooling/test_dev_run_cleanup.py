"""Keep dev-run on the isolated debug package. All tools are local fixtures."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest


SCRIPT = Path(__file__).resolve().parent / "dev-run.sh"
DEBUG = "io.github.kouzakiumi.dsh_pocket.rootdev"


@unittest.skipUnless(sys.platform.startswith("linux") and shutil.which("bash"), "Linux shell entry check")
class DevRunCleanupTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory(prefix="dev-run-")
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        self.script = root / "tooling/dev-run.sh"
        self.script.parent.mkdir()
        self.script.write_bytes(SCRIPT.read_bytes())
        apk = root / "app/build/app/outputs/apk/arm64/debug/app-arm64-debug.apk"
        apk.parent.mkdir(parents=True)
        apk.write_bytes(b"fixture")
        self.log = root / "calls"
        for name, body in {
            "adb": '''echo "$*" >> "$CALL_LOG"
case "$3 $4" in
  "shell dumpsys") echo 'flags=[ DEBUGGABLE ]' ;;
  "install -r") exit 23 ;;
esac
''',
            "aapt2": '''echo "package: name='$FIXTURE_PACKAGE' versionCode='123' versionName='1.0.0'"
echo application-debuggable
''',
        }.items():
            stub = root / name
            stub.write_text("#!/bin/sh\n" + body)
            stub.chmod(0o755)
        self.env = dict(PATH=str(root) + os.pathsep + os.environ["PATH"], CALL_LOG=str(self.log),
                        DSH_ANDROID_TOOLS=str(root / "no-sdk"), FIXTURE_PACKAGE=DEBUG)

    def run_entry(self, flag):
        return subprocess.run(["bash", str(self.script), "-s", "fixture", flag], env=self.env,
                              capture_output=True, text=True, timeout=5)

    def test_bad_apk_or_failed_install_cannot_restart_or_uninstall_an_app(self):
        self.env["FIXTURE_PACKAGE"] = DEBUG.removesuffix(".rootdev")
        self.assertNotEqual(self.run_entry("--no-build").returncode, 0)
        self.assertFalse(self.log.exists())
        self.env["FIXTURE_PACKAGE"] = DEBUG
        result = self.run_entry("--no-build")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("install did not report success", result.stderr)
        probe, install = self.log.read_text().splitlines()
        self.assertEqual(probe, f"-s fixture shell dumpsys package {DEBUG}")
        self.assertTrue(install.startswith("-s fixture install -r "))

    def test_only_the_debug_package_is_restarted(self):
        self.assertNotEqual(self.run_entry("--attach").returncode, 0)
        self.assertFalse(self.log.exists())
        result = self.run_entry("--restart")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(self.log.read_text().splitlines(), [
            f"-s fixture shell dumpsys package {DEBUG}",
            f"-s fixture shell am force-stop {DEBUG}",
            f"-s fixture shell monkey -p {DEBUG} -c android.intent.category.LAUNCHER 1",
        ])


if __name__ == "__main__":
    unittest.main()
