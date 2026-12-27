import os
import unittest
from unittest.mock import patch

from check_native_launch import PACKAGE, find_label, guard, launch


class LaunchTest(unittest.TestCase):
    @patch.dict(os.environ, GITHUB_ACTIONS="true")
    def test_requires_isolated_clean_emulator(self):
        debug = f"package: name='{PACKAGE}' versionCode='1'"
        guard(debug, "1", "")
        for args in [(debug, "0", ""), (debug, "1", PACKAGE),
                     (debug.replace(".nativecheck.rootdev", ""), "1", "")]:
            with self.assertRaises(RuntimeError):
                guard(*args)
        with patch.dict(os.environ, GITHUB_ACTIONS="false"), self.assertRaises(RuntimeError):
            guard(debug, "1", "")

    @patch("check_native_launch.shell")
    def test_uses_only_the_actual_launcher_alias(self, shell):
        component = f"{PACKAGE}/io.github.kouzakiumi.dsh_pocket.LauncherMist"
        shell.side_effect = [component, "Status: ok"]
        launch()
        query, start = shell.call_args_list
        self.assertIn("query-activities", query.args)
        self.assertIn("android.intent.category.LAUNCHER", query.args)
        self.assertEqual(("-n", component), start.args[-2:])
        for invalid in ["", component + "Alt", component + "\n" + component + "Alt"]:
            shell.side_effect = [invalid]
            with self.assertRaises(RuntimeError):
                launch()

    def test_tap_uses_visible_label_in_launcher_package_only(self):
        xml = f"""<hierarchy>
            <node package="android" text="Start" bounds="[0,0][60,60]"/>
            <node package="{PACKAGE}" text="Start" bounds="[0,0][0,0]"/>
            <node package="{PACKAGE}" text="开始" bounds="[60,300][300,372]"/>
        </hierarchy>"""
        self.assertEqual(("180", "336"), find_label(xml, ("Start", "开始")))
        self.assertIsNone(find_label(xml, ("Start",)))
