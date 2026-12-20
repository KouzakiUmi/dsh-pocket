#!/usr/bin/env python3
"""Check the exported guardian without installing it or running a root command."""
import hashlib
import importlib.util
import io
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
import unittest
import zipfile

ROOT = Path(__file__).resolve().parent
RELEASE13_SHA256 = '6892b010d385cbfa13a81181e4b2dace82c30af6c70f1aded697d58302784331'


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
        for marker in (b'personal-root-session.active', b'.credentials.yaml.lock', '--recover-credential-lock'.encode()):
            self.assertIn(marker, cleanup)
        self.assertIn(b'ce_available', self.entries['service.sh'])
        self.assertIn(b'cleanup_current boot', self.entries['service.sh'])
        self.assertIn(b'cleanup_current manual', self.entries['action.sh'])
        if os.environ.get('GUARDIAN_TEST_ZIP'):
            self.assertIn(b'--recover-credential-lock', self.entries['root-session'])

    def test_installer_recognizes_release13(self):
        self.assertIn(RELEASE13_SHA256.encode(), self.entries['customize.sh'])

    def _prepare_installer(self, root):
        """Run the real installer only against a temporary MODPATH/DIR.

        stat/chown/chcon are simulated so the test needs neither root nor an
        Android filesystem. sha256sum maps one marker to the published release13
        digest; all current-package hashing still uses the real system command.
        """
        module = root / 'module'
        module.mkdir()
        binary = module / 'root-session'
        binary.write_bytes(self.entries['root-session'])
        fixed = root / 'fixed'
        source = self.entries['customize.sh'].decode()
        directive = 'DIR=/data/adb/dsh-pocket'
        self.assertEqual(source.count(directive), 1)
        (module / 'customize.sh').write_text(source.replace(directive, f'DIR={shlex.quote(str(fixed))}'))

        commands = root / 'bin'
        commands.mkdir()
        marker = root / 'known-release13'
        marker.write_bytes(b'known-release13')
        chown_log = root / 'chown.log'
        chcon_log = root / 'chcon.log'
        real_sha256sum = shutil.which('sha256sum')
        self.assertIsNotNone(real_sha256sum)
        scripts = {
            'stat': '''#!/bin/sh
case "$2" in
  %u) printf '0\\n' ;;
  %a) printf '700\\n' ;;
  %u:%g:%a:%h) printf '0:0:700:1\\n' ;;
  *) exit 1 ;;
esac
''',
            'chown': '''#!/bin/sh
printf '%s\\n' "$*" >> "$GUARDIAN_TEST_CHOWN_LOG"
''',
            'chcon': '''#!/bin/sh
printf '%s\\n' "$*" >> "$GUARDIAN_TEST_CHCON_LOG"
''',
            'sha256sum': f'''#!/bin/sh
if cmp -s "$1" "$GUARDIAN_TEST_OLD_MARKER"; then
  printf '%s  %s\\n' "$GUARDIAN_TEST_OLD_SHA256" "$1"
else
  exec {shlex.quote(real_sha256sum)} "$@"
fi
''',
        }
        for name, content in scripts.items():
            path = commands / name
            path.write_text(content)
            path.chmod(0o755)
        runner = root / 'install.sh'
        runner.write_text('''#!/bin/sh
ui_print() { printf '%s\\n' "$*"; }
abort() { printf '%s\\n' "$*" >&2; exit 1; }
. "$MODPATH/customize.sh"
''')
        env = {
            **os.environ,
            'PATH': f'{commands}{os.pathsep}{os.environ.get("PATH", os.defpath)}',
            'MODPATH': str(module),
            'GUARDIAN_TEST_OLD_MARKER': str(marker),
            'GUARDIAN_TEST_OLD_SHA256': RELEASE13_SHA256,
            'GUARDIAN_TEST_CHOWN_LOG': str(chown_log),
            'GUARDIAN_TEST_CHCON_LOG': str(chcon_log),
        }
        return env, runner, fixed, binary, chown_log

    def _install(self, env, runner):
        return subprocess.run(['/bin/sh', str(runner)], env=env, text=True, capture_output=True, check=False)

    def test_known_release13_is_updated_atomically(self):
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            env, runner, fixed, binary, chown_log = self._prepare_installer(root)
            fixed.mkdir(mode=0o700)
            target = fixed / 'root-session'
            target.write_bytes(b'known-release13')
            target.chmod(0o700)

            result = self._install(env, runner)
            self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
            self.assertEqual(target.read_bytes(), self.entries['root-session'])
            self.assertEqual(target.stat().st_mode & 0o777, 0o700)
            self.assertEqual(binary.read_bytes(), self.entries['root-session'])
            self.assertIn('0:0', chown_log.read_text())
            self.assertEqual(list(fixed.glob('.root-session.*')), [])

    def test_current_version_can_be_installed_repeatedly_without_replacement(self):
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            env, runner, fixed, binary, _ = self._prepare_installer(root)
            first = self._install(env, runner)
            self.assertEqual(first.returncode, 0, first.stdout + first.stderr)
            target = fixed / 'root-session'
            before = target.stat()
            second = self._install(env, runner)
            self.assertEqual(second.returncode, 0, second.stdout + second.stderr)
            after = target.stat()
            self.assertEqual((after.st_dev, after.st_ino), (before.st_dev, before.st_ino))
            self.assertEqual(target.read_bytes(), self.entries['root-session'])
            self.assertEqual(binary.read_bytes(), self.entries['root-session'])
            self.assertEqual(list(fixed.glob('.root-session.*')), [])

    def test_unknown_predecessor_is_rejected_without_touching_it(self):
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            env, runner, fixed, binary, _ = self._prepare_installer(root)
            fixed.mkdir(mode=0o700)
            target = fixed / 'root-session'
            original = b'unknown-budget-build'
            target.write_bytes(original)
            target.chmod(0o700)

            result = self._install(env, runner)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('不是已知', result.stderr)
            self.assertEqual(target.read_bytes(), original)
            self.assertEqual(binary.read_bytes(), self.entries['root-session'])
            self.assertEqual(list(fixed.glob('.root-session.*')), [])

    def test_linked_target_is_rejected_without_touching_its_source(self):
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            env, runner, fixed, binary, _ = self._prepare_installer(root)
            fixed.mkdir(mode=0o700)
            original = root / 'original'
            original.write_bytes(b'keep-me')
            target = fixed / 'root-session'
            target.symlink_to(original)

            result = self._install(env, runner)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('类型或权限异常', result.stderr)
            self.assertTrue(target.is_symlink())
            self.assertEqual(original.read_bytes(), b'keep-me')
            self.assertEqual(binary.read_bytes(), self.entries['root-session'])

    def test_linked_fixed_directory_is_rejected_before_any_write(self):
        with tempfile.TemporaryDirectory() as raw:
            root = Path(raw)
            env, runner, fixed, binary, _ = self._prepare_installer(root)
            real = root / 'real-fixed'
            real.mkdir()
            fixed.symlink_to(real, target_is_directory=True)

            result = self._install(env, runner)
            self.assertNotEqual(result.returncode, 0)
            self.assertIn('符号链接', result.stderr)
            self.assertEqual(list(real.iterdir()), [])
            self.assertEqual(binary.read_bytes(), self.entries['root-session'])

    def test_packaged_binary_matches_installer_digest(self):
        expected = hashlib.sha256(self.entries['root-session']).hexdigest().encode()
        self.assertIn(expected, self.entries['customize.sh'])


if __name__ == '__main__':
    unittest.main()
