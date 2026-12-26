"""Regression coverage for the split between host and protocol test reports."""
from pathlib import Path
from tempfile import TemporaryDirectory
from unittest import TestCase
from unittest.mock import patch
from xml.etree import ElementTree as ET

import check_native_results as results


class NativeResultsTest(TestCase):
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
