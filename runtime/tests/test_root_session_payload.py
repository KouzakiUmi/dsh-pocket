"""Regression checks for the Core files that the Root APK rebuilds from npm archives."""
import importlib.util
import io
import json
from pathlib import Path
import tarfile
import tempfile
import unittest

RUNTIME = Path(__file__).resolve().parents[1]
spec = importlib.util.spec_from_file_location("root_builder", RUNTIME / "build-root-from-r20.py")
builder = importlib.util.module_from_spec(spec)
spec.loader.exec_module(builder)
MODULE = "node_modules/@deepseek-ai/dsh-session-persistence-jsonl/lib/dsh-go-deletion.mjs"


class RootSessionPayload(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.data = (RUNTIME / "session-deletion/core.mjs").read_bytes()
        self.inputs = {"patches": [], "deletionModuleSha256": builder.digest(self.data)}
        self.source = self.root / MODULE
        self.source.parent.mkdir(parents=True)
        self.source.write_bytes(self.data)

    def pack(self, files):
        path = self.root / "engine.tar.xz"
        with tarfile.open(path, "w:xz") as tar:
            for name, content in files.items():
                item = tarfile.TarInfo(name)
                item.size = len(content)
                tar.addfile(item, io.BytesIO(content))
        return path

    def engine_files(self):
        bridge = RUNTIME / 'bridge/dsh-go-bridge'
        files = {builder.BRIDGE + path.relative_to(bridge).as_posix(): path.read_bytes()
                 for path in (bridge / 'lib').rglob('*') if path.is_file()}
        files["opt/dsh-go/direct/proot-pid.mjs"] = (RUNTIME / "direct/proot-pid.mjs").read_bytes()
        for name in ('terminal', 'agent', 'retention', 'shells', 'stream', 'screen'):
            files[builder.DSH + 'node_modules/@deepseek-ai/dsh-api-terminal-controller/lib/types/' + name + '.js'] = b'export {};'
        return files

    def test_generated_module_survives_without_a_diff_of_its_own(self):
        entries = {}
        builder.add_patched_files(entries, self.root, self.inputs)
        installed = entries["opt/dsh/" + MODULE]
        self.assertEqual(installed.mode, 0o644)
        self.assertEqual(installed.read(), self.data)
        builder.check_session_payload(self.pack({**self.engine_files(), **{path: entry.read() for path, entry in entries.items()}}))

    def test_source_must_match_patch_report(self):
        self.source.write_bytes(b"outdated")
        with self.assertRaisesRegex(ValueError, "patched file checksum"):
            builder.add_patched_files({}, self.root, self.inputs)

    def test_rejects_missing_misplaced_or_modified_module_in_completed_layer(self):
        target = "opt/dsh/" + MODULE
        for files, error in [({}, "missing"), ({MODULE: self.data}, "missing"), ({target: b""}, "invalid")]:
            with self.subTest(error=error), self.assertRaisesRegex(ValueError, error + " engine component"):
                builder.check_session_payload(self.pack({**self.engine_files(), **files}))

    def test_rejects_a_missing_hive_or_gateway_module(self):
        files = {**self.engine_files(), builder.DSH + MODULE: self.data}
        for name in ('lib/hive/node.js', 'lib/agents/gateway-translate.js'):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, 'missing engine components'):
                builder.check_session_payload(self.pack({k: v for k, v in files.items() if k != builder.BRIDGE + name}))

    def test_rejects_missing_proot_helper(self):
        files = {**self.engine_files(), builder.DSH + MODULE: self.data}
        del files["opt/dsh-go/direct/proot-pid.mjs"]
        with self.assertRaisesRegex(ValueError, "missing engine components.*proot-pid"):
            builder.check_session_payload(self.pack(files))

    def test_android_manifest_does_not_advertise_removed_bundles(self):
        deps = {"@deepseek-ai/dsh-cua-bundle": "0.3", "@deepseek-ai/dsh-cua-mcp": "0.3",
                "@deepseek-ai/dsh-session-persistence-jsonl": "0.3"}
        payload = builder.rt.android_dsh_manifest({"dependencies": deps})
        self.assertEqual(json.loads(payload)["dependencies"], {"@deepseek-ai/dsh-session-persistence-jsonl": "0.3"})

    def test_pocket_rebuild_keeps_support_but_never_donor_core_files(self):
        files = {'opt/dsh/node_modules/outdated.js': b'old', 'opt/dsh-go/dsh-go-bridge/lib/index.js': b'bridge',
                 'opt/node/bin/node': b'node', 'opt/dsh-other/file': b'not core'}
        archive = self.pack(files)
        layer = {'asset': archive.name, 'sha256': builder.file_digest(archive)}
        counts = dict.fromkeys(('dir', 'file', 'symlink'), 0)
        entries = builder.read_layer(self.root, layer, engine=True, keep_support=True, counts=counts)
        self.assertEqual(counts['file'], len(files))
        self.assertEqual({name: item.read() for name, item in entries.items()},
                         {name: data for name, data in files.items() if not name.startswith('opt/dsh/')})
        with self.assertRaisesRegex(ValueError, 'checksum'):
            builder.read_layer(self.root, dict(layer, sha256='0' * 64), engine=True, keep_support=True)

    def test_web_profile_loads_only_packaged_bundles(self):
        meta = {"name": "@deepseek-ai/dsh-web-app",
                "dependencies": {"@deepseek-ai/dsh-cua": "0.3", "cordova": "1"},
                "dsh": {"bundle": {"patch": ["./cordis.patch.yml", "./cua.patch.yml",
                                             "./presets/standard.patch.yml"]}}}
        payload = json.loads(builder.rt.android_dsh_manifest(meta))
        self.assertEqual(payload["dsh"]["bundle"]["patch"], ["./cordis.patch.yml", "./presets/standard.patch.yml"])
        self.assertEqual(payload["dependencies"], {"cordova": "1"})
        self.assertIn("node_modules/@deepseek-ai/dsh-web-app/package.json", builder.rt.ANDROID_MANIFESTS)


if __name__ == "__main__":
    unittest.main()
