from unittest import TestCase

from pocket_native_change import native_only


class ReleaseCoverageTest(TestCase):
    def test_never_use_an_incomplete_or_divergent_delta(self):
        item = dict(status="modified", filename="native/feature-chat/Chat.kt")
        for diff in ({}, dict(status="ahead", files=[]), dict(status="ahead", files=[item] * 300),
                     dict(status="diverged", files=[item])):
            self.assertFalse(native_only(diff))
        self.assertTrue(native_only(dict(status="ahead", files=[item])))
        for path in ("app/lib/state/chat_state.dart", "packages/dsh_client/test/x.dart",
                     "app/lib/l10n/app_en.arb", "tooling/build-pocket.sh"):
            self.assertFalse(native_only(dict(status="ahead", files=[item, dict(item, filename=path)])))
            self.assertFalse(native_only(dict(status="ahead", files=[dict(item, previous_filename=path)])))

    def test_recognize_only_the_version_field(self):
        for path, template in (("app/pubspec.yaml", "version: {}"),
                               ("app/lib/state/app_info.dart",
                                "  static const version = String.fromEnvironment('DSH_APP_VERSION', defaultValue: '{}');")):
            change = dict(filename=path, status="modified", additions=1, deletions=1,
                          patch="@@ -1 +1 @@\n-" + template.format("2.3.34+1") + "\n+" + template.format("2.3.35+1"))
            self.assertTrue(native_only(dict(status="ahead", files=[change])))
            for patch in ("", "-dependencies:\n+dev_dependencies:", change["patch"] + "\n+extra: true"):
                self.assertFalse(native_only(dict(status="ahead", files=[dict(change, patch=patch)])))
