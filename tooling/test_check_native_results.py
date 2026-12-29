"""Regression coverage for the split between host and protocol test reports."""
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch
from xml.etree import ElementTree as ET

import check_native_results as results


class NativeResultsTest(TestCase):
    def test_device_jobs_require_all_reports_once(self):
        smoke = results.suite_modules("device", "smoke")
        compose = results.suite_modules("device", "compose")
        self.assertEqual(set(smoke), {"smoke"})
        self.assertIn("feature-chat", compose)
        groups = [results.suite_modules("device", name) for name in ("chat", "settings", "platform")]
        self.assertEqual(sum(map(len, groups)), len(compose))
        self.assertEqual(groups[0] | groups[1] | groups[2], compose)
        self.assertTrue(all(groups))
        self.assertIn("feature-agent", groups[2])
        self.assertIn("AgentThemeTest", groups[2]["feature-agent"])
        self.assertTrue(smoke.keys().isdisjoint(compose))
        self.assertEqual(smoke | compose, results.SUITES["device"][1])
        self.assertEqual(set(results.suite_modules("device", "conversations")),
                         {"core-platform", "feature-chat", "feature-agent", "feature-settings", "feature-shell"})
        with self.assertRaises(SystemExit):
            results.suite_modules("device", "other")
        with self.assertRaises(SystemExit):
            results.suite_modules("unit", "smoke")

    def test_plugin_must_pass_in_the_gradle_root(self):
        with TemporaryDirectory() as tmp, patch.object(results, "NATIVE", Path(tmp)):
            directory, modules = results.SUITES["unit"]
            for module, classes in modules.items():
                if module == ".":
                    continue
                folder = Path(tmp) / module / "build" / directory
                folder.mkdir(parents=True)
                suite = ET.Element("testsuite")
                for name in classes:
                    ET.SubElement(suite, "testcase", classname="example." + name)
                # Even a passing copy in the protocol module cannot satisfy the host check.
                if module == "core-protocol":
                    ET.SubElement(suite, "testcase", classname="example.NativeSessionPluginTest")
                ET.ElementTree(suite).write(folder / "TEST-module.xml")

            with self.assertRaisesRegex(SystemExit, "NativeSessionPluginTest"):
                results.verify("unit")
            root = Path(tmp) / "build" / directory
            root.mkdir(parents=True)
            report = root / "TEST-host.xml"
            case = '<testsuite><testcase classname="example.NativeSessionPluginTest">{}</testcase></testsuite>'
            for status in ("skipped", "failure", "error"):
                report.write_text(case.format(f"<{status}/>"), encoding="utf-8")
                with self.assertRaisesRegex(SystemExit, "NativeSessionPluginTest"):
                    results.verify("unit")
            report.write_text(case.format(""), encoding="utf-8")
            results.verify("unit")
