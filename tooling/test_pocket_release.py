import base64
import hashlib
import json
import os
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch
import zipfile

sys.dont_write_bytecode = True
sys.path.insert(0, str(Path(__file__).resolve().parent))
import pocket_release as release


class PocketReleaseTests(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.work = Path(temp.name)
        self.apk = self.work / 'base.apk'
        self.out = self.work / 'runtime'
        with zipfile.ZipFile(self.apk, 'w') as z:
            z.writestr(release.MANIFEST, json.dumps({
                'abi': release.ABI,
                'dshVersion': '0.3.0-rc.2',
                'runtimeVersion': 'r26-dsh0.3.0-rc.2-node26.15.0-test',
                'jniLibs': dict.fromkeys(release.JNI),
            }))
            z.writestr('assets/runtime/licenses/tool.txt', 'notice')
            z.writestr('assets/dsh-pocket-plugins.zip', b'plugins')
            z.writestr('assets/flutter_assets/assets/guardian/dsh-pocket-guardian.zip', b'guardian')
            for name in [*release.JNI, 'libapp.so', 'libflutter.so']:
                z.writestr('lib/arm64-v8a/' + name, name)
        self.sha = release.digest(self.apk)

    def test_extract_only_runtime_and_four_pinned_libraries(self):
        release.extract(self.apk, self.out, self.sha)
        self.assertEqual({str(f.relative_to(self.out).as_posix()) for f in self.out.rglob('*') if f.is_file()}, {
            release.MANIFEST, 'assets/runtime/licenses/tool.txt',
            *('jniLibs/arm64-v8a/' + name for name in release.JNI),
        })

    def test_bad_sha_or_path_leaves_no_published_runtime(self):
        with self.assertRaisesRegex(ValueError, 'SHA-256'):
            release.extract(self.apk, self.out, '0' * 64)
        self.assertFalse(self.out.exists())
        with zipfile.ZipFile(self.apk, 'a') as z:
            z.writestr('assets/runtime/../../../outside', b'unsafe')
        with self.assertRaisesRegex(ValueError, 'asset path'):
            release.extract(self.apk, self.out, release.digest(self.apk))
        self.assertFalse(self.out.exists())
        self.assertFalse((self.work / 'outside').exists())

    def test_keeps_an_existing_different_runtime(self):
        self.out.mkdir()
        with self.assertRaisesRegex(ValueError, 'Preserving'):
            release.extract(self.apk, self.out, self.sha)
        self.assertEqual(list(self.out.iterdir()), [])

    def release_apk(self, checksum=None, corrupt_backend=False, *, revision='r31', core='0.4.0-rc.2', lock=None,
                    missing=None, empty=None):
        engine = b'rebuilt engine'
        asset = 'engine-arm64-v8a.tar.xz'
        with zipfile.ZipFile(self.apk) as old, zipfile.ZipFile(self.work / 'release.apk', 'w') as new:
            new.writestr('assets/runtime/' + asset, engine)
            backend = b'export const test = true;'
            for name in release.AGENT_FILES:
                if name == missing:
                    continue
                content = b'' if name == empty else b'fixture'
                if name.endswith('agent-backends.mjs'):
                    content = b'corrupt' if corrupt_backend else backend
                elif name.endswith('manifest.json'):
                    content = json.dumps({'files': {'agent-backends.mjs': {
                        'bytes': len(backend), 'sha256': hashlib.sha256(backend).hexdigest()}}})
                new.writestr(release.AGENT_HOST + name, content)
            for path in old.namelist():
                if path.endswith(('/libapp.so', '/libflutter.so')):
                    continue
                data = old.read(path)
                path = path.replace('assets/flutter_assets/assets/', 'assets/')
                if path == release.MANIFEST:
                    manifest = json.loads(data)
                    manifest.update(dshVersion=core, runtimeVersion=f'{revision}-dsh{core}-node26.15.0-test',
                                    build={'dshLockSha256': lock or release.CORE_LOCK},
                                    layers={'engine': {'asset': asset, 'sha256': checksum or hashlib.sha256(engine).hexdigest()}})
                    data = json.dumps(manifest)
                new.writestr(path, data)
        return self.work / 'release.apk'

    def test_agent_host_command_dispatch_must_ship_intact(self):
        for path in ('lib/agents/routes.js', 'lib/agents/commands.js'):
            with self.subTest(path=path):
                self.assertIn(path, release.AGENT_FILES)
                with self.assertRaisesRegex(KeyError, path):
                    release.verify_apk(self.release_apk(missing=path), self.work, '1.9.2', 42)
                with self.assertRaisesRegex(ValueError, 'Empty Android asset'):
                    release.verify_apk(self.release_apk(empty=path), self.work, '1.9.2', 42)

    def test_signer_requires_rebuilt_engine_and_current_lock(self):
        lock = release.ROOT / 'runtime/locks/dsh-0.4.0-rc.2/package-lock.json'
        self.assertEqual(release.digest(lock), release.CORE_LOCK)
        with self.assertRaisesRegex(ValueError, 'Unexpected runtime'):
            release.verify_apk(self.apk, self.work, '1.9.2', 42)
        for bad in (dict(revision='r30'), dict(core='0.4.0-rc.1')):
            with self.assertRaisesRegex(ValueError, 'Unexpected runtime'):
                release.verify_apk(self.release_apk(**bad), self.work, '1.9.2', 42)
        with self.assertRaisesRegex(ValueError, 'Unexpected Core lock'):
            release.verify_apk(self.release_apk(lock='0' * 64), self.work, '1.9.2', 42)
        with self.assertRaisesRegex(ValueError, 'Unexpected engine'):
            release.verify_apk(self.release_apk(release.DONOR_ENGINE), self.work, '1.9.2', 42)
        with self.assertRaisesRegex(ValueError, 'checksum'):
            release.verify_apk(self.release_apk('0' * 64), self.work, '1.9.2', 42)
        with self.assertRaisesRegex(ValueError, 'Agent backend checksum'):
            release.verify_apk(self.release_apk(corrupt_backend=True), self.work, '2.0.0', 42)

    def test_declared_package_build_and_certificate_are_verified(self):
        self.apk = self.release_apk()
        name = release.PACKAGE
        badging = f"package: name='{name}' versionCode='42' versionName='1.9.2'\nnative-code: 'arm64-v8a'\n"
        cert = f'Signer #1 certificate SHA-256 digest: {release.CERT}\n'
        with patch.object(release.subprocess, 'check_output', side_effect=[badging, cert]):
            release.verify_apk(self.apk, self.work, '1.9.2', 42)
        with patch.object(release.subprocess, 'check_output', return_value=badging):
            with self.assertRaisesRegex(ValueError, 'package'):
                release.verify_apk(self.apk, self.work, '1.9.2', 43)
        with patch.object(release.subprocess, 'check_output', side_effect=[badging, cert.replace(release.CERT, '0'*64)]):
            with self.assertRaisesRegex(ValueError, 'certificate'):
                release.verify_apk(self.apk, self.work, '1.9.2', 42)

    def test_signer_uses_temporary_key_and_no_password_in_arguments(self):
        env = {'POCKET_SIGNING_KEY': base64.b64encode(b'test fixture').decode(),
               'POCKET_SIGNING_PASSWORD': 'placeholder-for-test'}
        with patch.dict(os.environ, env), patch.object(release, 'verify_apk') as verify, \
                patch.object(release.subprocess, 'run') as call, patch.object(release, 'digest', return_value='test'):
            release.sign(self.apk, self.out, self.work, '1.9.2', 42)
            args = call.call_args.args[0]
            self.assertFalse(Path(args[args.index('--ks') + 1]).exists())
            self.assertFalse(any(env['POCKET_SIGNING_PASSWORD'] in str(arg) for arg in args))
            self.assertNotIn('POCKET_SIGNING_KEY', call.call_args.kwargs['env'])
            self.assertEqual(verify.call_args.args[0].name, 'dsh-pocket-1.9.2-arm64.apk')


if __name__ == '__main__':
    unittest.main()
