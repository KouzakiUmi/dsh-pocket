"""Pocket's build accepts package-manager overrides only from the user's configuration."""
import hashlib
import json
from pathlib import Path
import runpy
import tempfile
import unittest
from unittest.mock import patch

RUNTIME = Path(__file__).resolve().parents[1]
builder = runpy.run_path(str(RUNTIME / "build-root-from-r20.py"))
rt = builder["rt"]
dev = builder["module"]("pocket_dev")


class PocketInputs(unittest.TestCase):
    def test_npm_locks_use_official_urls_and_integrity(self):
        for lock in sorted((RUNTIME / "locks").glob("*/package-lock.json")):
            for package in json.loads(lock.read_bytes())["packages"].values():
                if "resolved" in package:
                    self.assertTrue(package["resolved"].startswith("https://registry.npmjs.org/"), lock)
                    self.assertIn("integrity", package)

    def test_launch_profile_and_web_overlay_leave_configuration_to_the_user(self):
        self.assertEqual(rt.registry_defaults()["pluginRegistries"]["order"], ["https://registry.npmjs.org/"])
        self.assertIn("{GUEST_ENV}", rt.launch_template()["argv"])
        self.assertNotIn("config_registry=", json.dumps(rt.launch_template()).lower())
        overlay = rt.overlay_entries({}, with_pnpm=True, with_bridge=True)
        self.assertNotIn(b"registry=", overlay["opt/node/etc/npmrc"].read())
        self.assertNotIn(b"config_registry=", overlay["etc/profile.d/dsh-app.sh"].read())
        web = overlay[rt.DSH_WEB_PATCH.lstrip("/")].read()
        self.assertIn(b"dsh-go-bridge", web)
        self.assertNotIn(b"- id: plugin-manager\n", web)
        self.assertNotIn(b"fallbackRegistries", web)
        self.assertNotIn("root/.npmrc", overlay)

    def test_local_web_uses_the_live_loopback_handshake_while_offline(self):
        def overlay(version, bridge=True):
            files = rt.overlay_entries({"dshVersion": version}, with_pnpm=True, with_bridge=bridge)
            return files[rt.DSH_WEB_PATCH.lstrip("/")].read()

        patch = overlay(builder["VERSION"])
        self.assertIn(b"- id: connection\n  config:\n    recovery:\n      followBrowserNetwork: false\n", patch)
        self.assertIn(b"- id: dsh-go-bridge", patch)
        self.assertNotIn(b"trustedHosts", patch)
        self.assertNotIn(b"followBrowserNetwork", overlay(builder["VERSION"], bridge=False))
        self.assertIn(b"followBrowserNetwork", overlay("0.3.0-rc.4"))
        self.assertNotIn(b"followBrowserNetwork", overlay("0.2.1-rc.4"))

    def test_linux_tool_cache_must_match_both_size_and_sha256(self):
        data = b"valid"
        record = dict(filename="pool/main/test.deb", size=len(data), sha256=hashlib.sha256(data).hexdigest())
        with tempfile.TemporaryDirectory() as temp, patch.object(dev, "CACHE", Path(temp)):
            path = Path(temp) / "debs/test.deb"
            path.parent.mkdir()
            path.write_bytes(data)
            with patch.object(dev.subprocess, "run") as fetch:
                self.assertEqual(dev.fetch(record), str(path))
                fetch.assert_not_called()
                path.write_bytes(b"other")
                fetch.return_value.returncode = 1
                with self.assertRaisesRegex(ValueError, "test.deb"):
                    dev.fetch(record)

    def test_compiler_aliases_resolve_inside_the_guest(self):
        base = {"usr/bin/" + name: rt.Entry("file", 0o755, data=name.encode())
                for name in ("gcc", "g++", "cpp", "c89-gcc", "c99-gcc")}
        dev.alternatives(rt, base)
        rt.normalize_entries(base, {"relativizedSymlinks": 0})
        for path, command in [("usr/bin/cc", b"gcc"), ("usr/bin/c++", b"g++"), ("usr/lib/cpp", b"cpp")]:
            self.assertEqual(rt.archive_file(base, path).read(), command)


if __name__ == "__main__":
    unittest.main()
