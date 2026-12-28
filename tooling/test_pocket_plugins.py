"""Release guards for the upstream selector, frozen graph and offline update marker."""
import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parent))
import bundle_plugins as bundle
import resolve_pocket_plugins as upstream


class PluginReleaseTests(unittest.TestCase):
    def setUp(self):
        self.manifest, self.lock = bundle.metadata()
        self.name = 'dsh-unified-router'
        self.base = self.lock['node_modules/' + self.name]

    def candidate(self, version):
        url = self.base['resolved'].replace(self.base['version'] + '.tgz', version + '.tgz')
        return dict(self.base, version=version, resolved=url)

    def test_select_only_newer_compatible_stable_versions(self):
        latest = self.candidate('0.100.1')
        for value, compatible, expected in [
            (latest, True, latest), (latest, False, self.base), (self.candidate('0.9.100'), True, self.base),
            (self.candidate('1.0.0-rc.1'), True, self.base), (dict(latest, deprecated='removed'), True, self.base),
        ]:
            self.assertEqual(upstream.select(self.name, self.base, value, lambda _: compatible)[0], expected)

    def test_disallow_mirrors_install_hooks_license_drift_and_same_version_replacement(self):
        for changes in ({'integrity': 'sha512-' + 'A' * 86 + '=='}, {'integrity': 'sha512-invalid'},
                        {'resolved': 'https://example.com/plugin.tgz'}, {'license': 'UNLICENSED'},
                        {'hasInstallScript': True}):
            with self.assertRaises(ValueError):
                upstream.select(self.name, self.base, dict(self.base, **changes), lambda _: True)

    def test_snapshot_is_separate_and_rejects_unreviewed_dependencies(self):
        def fetch(name, tag, work):
            return self.candidate('2.0.0') if name == self.name else self.lock['node_modules/' + name]
        with tempfile.TemporaryDirectory() as temp, patch('builtins.print'), patch.object(upstream, 'fetch', fetch), \
                patch.object(upstream, 'runtime_checker', return_value=lambda _: True), \
                patch.dict(upstream.os.environ, {'GITHUB_STEP_SUMMARY': ''}):
            out = Path(temp) / 'snapshot'
            upstream.resolve(out, {})
            self.assertEqual(bundle.metadata(out)[0]['dependencies'][self.name], '2.0.0')
            self.assertEqual(bundle.metadata()[0], self.manifest)
            path = out / 'package-lock.json'
            lock = json.loads(path.read_bytes())
            lock['packages']['node_modules/' + self.name]['dependencies'] = {'other': 'file:../other'}
            upstream.write_json(path, lock)
            with self.assertRaises(ValueError):
                bundle.metadata(out)

    def test_marker_is_path_sorted_and_uses_relative_utf8_names(self):
        prefix = 'node_modules/dsh-prompt-zh/'
        files = {prefix + '图': b'p', prefix + 'lib/index.js': b'js'}
        expected = hashlib.sha256()
        for path in ['lib/index.js', '图']:
            expected.update(path.encode() + b'\0' + hashlib.sha256(files[prefix + path]).hexdigest().encode() + b'\n')
        record = bundle.managed_record(self.lock, files, files.__getitem__)
        self.assertEqual(record['packages']['dsh-prompt-zh']['sha256'], expected.hexdigest())
        self.assertEqual(set(record['legacy']), bundle.PACKAGES)
        self.assertEqual(record['legacy'][self.name]['version'], '0.9.68')

    def test_runtime_uses_dsh_engine_before_peer_ranges_and_checks_target_node(self):
        with tempfile.TemporaryDirectory() as temp:
            compatible = upstream.runtime_checker({'dshVersion': '0.4.0-rc.1', 'nodeVersion': '26.15.0'}, Path(temp))
            old = {'@deepseek-ai/dsh': '0.3.0-rc.2'}
            self.assertFalse(compatible({'peerDependencies': old}))
            self.assertFalse(compatible({'engines': {'dsh': '>=0.2.1 <0.3.1-0'}}))
            self.assertTrue(compatible({'engines': {'dsh': '>=0.2.1 <0.5.0-0'}, 'peerDependencies': old}))
            self.assertFalse(compatible({'engines': {'dsh': ''}}))
            self.assertFalse(compatible({'engines': {'node': '>=27'}}))
            self.assertTrue(all(compatible(p) for k, p in self.lock.items() if k))


if __name__ == '__main__':
    unittest.main()
