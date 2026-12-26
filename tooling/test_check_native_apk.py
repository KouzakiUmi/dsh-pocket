"""Regression fixtures for the native build guard."""
import io
import unittest
import zipfile

from check_native_apk import APP, NATIVE, REQUIRED_CLASSES, verify_code, verify_record
from test_check_apk_jni import dex_fixture


class NativeApkTest(unittest.TestCase):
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
