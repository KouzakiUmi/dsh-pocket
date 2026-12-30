"""Regression fixtures for the native build guard."""
import io
import re
import unittest
import zipfile

from check_native_apk import APP, NATIVE, PACKAGE, REQUIRED_CLASSES, ROOT, verify_code, verify_launcher, verify_manifest, verify_record, verify_speech_libraries
from test_check_apk_jni import dex_fixture


class NativeApkTest(unittest.TestCase):
    def test_caption_binding_is_required_and_unused_wrappers_excluded(self):
        with zipfile.ZipFile(io.BytesIO(), "w") as apk:
            with self.assertRaises(KeyError):
                verify_speech_libraries(apk)
            apk.writestr("lib/arm64-v8a/libsherpa-onnx-jni.so", b"binding")
            verify_speech_libraries(apk)
            apk.writestr("lib/arm64-v8a/libsherpa-onnx-c-api.so", b"unused")
            with self.assertRaisesRegex(ValueError, "Unused speech library"):
                verify_speech_libraries(apk)

    def test_manifest_requires_exact_identity_sdk_levels_launcher_and_abi(self):
        version, code = re.search(r"^version: ([0-9.]+)\+(\d+)$",
                                  (ROOT / "app/pubspec.yaml").read_text(encoding="utf-8"), re.M).groups()
        badge = (f"package: name='{PACKAGE}.nativecheck' versionCode='{code}' versionName='{version}' "
                 "platformBuildVersionName='16'\nminSdkVersion:'26'\ntargetSdkVersion:'28'\n"
                 "native-code: 'arm64-v8a'\n")
        xml = (ROOT / "app/android/app/src/main/AndroidManifest.xml").read_text(encoding="utf-8").replace(
            'android:name=".', f'android:name="{PACKAGE}.'
        ).replace('android:targetActivity=".', f'android:targetActivity="{PACKAGE}.')
        verify_launcher(xml)
        with self.assertRaises(ValueError):
            verify_launcher(xml.replace(f'targetActivity="{PACKAGE}.MainActivity"', 'targetActivity="Other"'))
        verify_manifest(badge)
        production = badge.replace(".nativecheck", "").replace(f"versionCode='{code}'", "versionCode='12261814'")
        verify_manifest(production, release_number=12261814)
        with self.assertRaises(ValueError):
            verify_manifest(badge, release_number=12261814)
        verify_manifest(badge.replace("minSdkVersion", "sdkVersion"))
        for changed in (
            badge.replace("minSdkVersion:'26'", ""), badge.replace("'26'", "'27'"),
            badge.replace("'28'", "'36'"), badge + "sdkVersion:'25'\n",
            badge.replace(".nativecheck", ""),
            badge.replace("'arm64-v8a'", "'arm64-v8a' 'x86_64'"),
        ):
            with self.subTest(changed=changed), self.assertRaises(ValueError):
                verify_manifest(changed)

    def check(self, classes, extras=None):
        with zipfile.ZipFile(io.BytesIO(), "w") as apk:
            apk.writestr("classes.dex", dex_fixture(REQUIRED_CLASSES))
            apk.writestr("classes2.dex", dex_fixture(classes))
            for name, body in (extras or {}).items():
                apk.writestr(name, body)
            verify_code(apk)

    def test_multidex_service_build_passes(self):
        self.check(NATIVE)

    def test_missing_launcher_definition_fails(self):
        with self.assertRaisesRegex(ValueError, "Missing native classes"):
            self.check(NATIVE - {APP + "MainActivity;"})

    def test_flutter_runtime_and_old_android_classes_fail_even_in_secondary_dex(self):
        for name in ("lib/arm64-v8a/libapp.so", "lib/arm64-v8a/libflutter.so",
                     "assets/flutter_assets/asset.bin", "assets/kernel_blob.bin"):
            with self.subTest(name=name), self.assertRaisesRegex(ValueError, "Embedded Dart"):
                self.check(NATIVE, {name: b"x"})
        for old in ("Lio/flutter/app/FlutterActivity;", APP + "nativeui/NativeSessionList;",
                    APP + "core/protocol/LegacyDartCarrierBridge;"):
            with self.subTest(name=old), self.assertRaisesRegex(ValueError, "Legacy Android"):
                self.check(NATIVE, {"classes10.dex": dex_fixture({old})})

    def test_same_length_guest_replacement_fails(self):
        with zipfile.ZipFile(io.BytesIO(), "w") as apk:
            apk.writestr("lib.so", b"other")
            with self.assertRaisesRegex(ValueError, "Incorrect digest"):
                verify_record(apk, "lib.so", {"bytes": 5, "sha256": "0" * 64})
