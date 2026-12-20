#!/usr/bin/env python3
"""Check the exported guardian without installing it or running a root command."""
import importlib.util
import io
import os
from pathlib import Path
import unittest
import zipfile

ROOT = Path(__file__).resolve().parent


def package():
    # CI provides the actual NDK build. The standalone tests need only Python.
    if path := os.environ.get('GUARDIAN_TEST_ZIP'):
        return Path(path).read_bytes()
    spec = importlib.util.spec_from_file_location('guardian_build', ROOT / 'build.py')
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module.package(b'synthetic-root-session-binary')


class GuardianCleanupTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        with zipfile.ZipFile(io.BytesIO(package())) as archive:
            cls.entries = {name: archive.read(name) for name in archive.namelist()}

    def test_no_tmp_rotation_or_tool_limits(self):
        self.assertEqual(set(self.entries), {
            'module.prop', 'customize.sh', 'service.sh', 'action.sh', 'cleanup.sh', 'root-session',
        })
        for name, content in self.entries.items():
            for token in (b'guest-tmp', b'dsh-go-boots', b'.dsh-tool-budget', b'DSHPocketTool',
                          b'/dev/memcg', b'memory.limit_in_bytes'):
                self.assertNotIn(token, content, name)
        self.assertNotIn(b'/tmp', self.entries['service.sh'])

    def test_marker_and_empty_credential_lock_cleanup(self):
        cleanup = self.entries['cleanup.sh']
        for marker in (b'personal-root-session.active', b'.credentials.yaml.lock', b'--recover-credential-lock'):
            self.assertIn(marker, cleanup)
        self.assertIn(b'ce_available', self.entries['service.sh'])
        self.assertIn(b'cleanup_current boot', self.entries['service.sh'])
        self.assertIn(b'cleanup_current manual', self.entries['action.sh'])
        if os.environ.get('GUARDIAN_TEST_ZIP'):
            self.assertIn(b'--recover-credential-lock', self.entries['root-session'])

    def test_installer_recognizes_release13(self):
        self.assertIn(b'6892b010d385cbfa13a81181e4b2dace82c30af6c70f1aded697d58302784331',
                      self.entries['customize.sh'])


if __name__ == '__main__':
    unittest.main()
