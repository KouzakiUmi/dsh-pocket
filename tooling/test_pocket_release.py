import base64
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

    def test_declared_package_build_and_certificate_are_verified(self):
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
