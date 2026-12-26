import json
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import pocket_l10n as g  # noqa: E402


def write_arbs(root: Path, zh: dict, **override):
    for loc in g.LOCALES:
        data = dict(override.get(loc, zh))
        data["@@locale"] = loc
        (root / f"app_{loc}.arb").write_text(json.dumps(data, ensure_ascii=False), encoding="utf-8")


BASE = {
    "title": "标题 \"$x\" \\ 行\n二",
    "count": "{n} 个",
    "@count": {"placeholders": {"n": {"type": "int", "format": "decimalPattern"}}},
    "lines": "{count, plural, =1{1 line} other{{lines} lines}} · {chars}",
    "@lines": {"placeholders": {"count": {"type": "int"}, "lines": {"type": "int"}, "chars": {"type": "int"}}},
    "kind": "{k, select, a{A{n}} other{O}}",
    "@kind": {"placeholders": {"k": {"type": "String"}, "n": {"type": "int"}}},
    "in": "keyword",
    "noMeta": "{text} here",
}


class ParserTest(unittest.TestCase):
    def test_nested_plural_select(self):
        nodes = g.parse_message("{c, plural, =1{x {s, select, a{A} other{B}}} other{y}}")
        self.assertEqual(g.collect_args(nodes), {"c": "plural", "s": "select"})

    def test_missing_other_rejected(self):
        with self.assertRaises(g.L10nError):
            g.parse_message("{c, plural, =1{x}}")

    def test_unbalanced(self):
        for bad in ("{a, plural, other{x}",):
            with self.assertRaises(g.L10nError):
                g.parse_message(bad)


    def test_relax_literal_braces(self):
        nodes = g.parse_message("a ${…} b } c")
        self.assertEqual([type(n).__name__ for n in nodes], ["Text"])
        self.assertEqual(nodes[0].value, "a ${…} b } c")


class GenerateTest(unittest.TestCase):
    def test_android_system_labels_use_the_same_catalogs_and_escape_xml(self):
        from xml.etree import ElementTree
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            write_arbs(root, {"commonNewChat": "新对话"}, en={"commonNewChat": "Chat & <compose>"})
            g.android_labels(root, root / "res")
            labels = list((root / "res").glob("values*/shell_labels.xml"))
            self.assertEqual(len(g.LOCALES), len(labels))
            for item in labels:
                label = ElementTree.parse(item).find("string")
                self.assertEqual("shell_tile_new_chat", label.get("name"))
                self.assertEqual('"Chat & <compose>"' if item.parent.name == "values" else '"新对话"', label.text)
            write_arbs(root, {"commonNewChat": "Chat {id}"})
            with self.assertRaises(g.L10nError):
                g.android_labels(root, root / "res")

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.arb = self.root / "arb"
        self.arb.mkdir()

    def tearDown(self):
        self.tmp.cleanup()

    def test_generates_expected_shapes(self):
        write_arbs(self.arb, BASE)
        files = g.generate(self.arb)
        acc = files["L10nAccessors000.kt"]
        self.assertIn("fun L10n.count(n: Long): String = when (this.locale)", acc)
        self.assertIn("val L10n.`in`: String get() = literal000(0)", acc)
        self.assertIn("val L10n.title: String get() = literal000(1)", acc)
        self.assertIn("L10nStringsEn000.literals[index]", acc)
        self.assertIn("fun L10n.noMeta(text: String): String", acc)
        self.assertIn("fun L10n.lines(count: Long, lines: Long, chars: Long)", acc)
        zh = files["L10nStringsZh000.kt"]
        self.assertIn('\\"\\$x\\" \\\\ 行\\n二', zh)
        self.assertIn("L10nFormat.decimal(L10nLocale.Zh, n)", zh)
        self.assertIn("count == 1L ->", zh)
        self.assertIn('"${when (k) { "a" -> "A${n}"', zh)
        self.assertIn("SHARD_COUNT: Int = 1", files["L10nManifest.kt"])

    def test_deterministic_and_check(self):
        write_arbs(self.arb, BASE)
        out = self.root / "out"
        self.assertEqual(g.generate(self.arb), g.generate(self.arb))
        self.assertEqual(g.main(["generate", "--arb-dir", str(self.arb), "--out", str(out)]), 0)
        self.assertEqual(g.main(["check", "--arb-dir", str(self.arb), "--out", str(out)]), 0)
        (out / "L10nAccessors000.kt").write_text("x")
        self.assertEqual(g.main(["check", "--arb-dir", str(self.arb), "--out", str(out)]), 1)

    def test_stale_files_removed(self):
        write_arbs(self.arb, BASE)
        out = self.root / "out"
        out.mkdir()
        (out / "L10nStringsZh999.kt").write_text("old")
        g.write_files(g.generate(self.arb), out)
        self.assertFalse((out / "L10nStringsZh999.kt").exists())

    def test_sharding_bounds_class_size(self):
        big = {f"k{i:04d}": f"v{i}" for i in range(g.SHARD_SIZE * 2 + 1)}
        write_arbs(self.arb, big)
        files = g.generate(self.arb)
        self.assertIn("L10nAccessors002.kt", files)
        self.assertNotIn("L10nAccessors003.kt", files)
        self.assertEqual(len(files), 3 * 7 + 1)

    def test_missing_key_in_locale_fails(self):
        en = dict(BASE)
        del en["title"]
        write_arbs(self.arb, BASE, en=en)
        with self.assertRaisesRegex(g.L10nError, "en: missing key title"):
            g.generate(self.arb)

    def test_undeclared_placeholder_fails(self):
        ru = dict(BASE)
        ru["count"] = "{n} {extra}"
        write_arbs(self.arb, BASE, ru=ru)
        with self.assertRaisesRegex(g.L10nError, "extra"):
            g.generate(self.arb)

    def test_wrong_locale_tag_fails(self):
        write_arbs(self.arb, BASE)
        p = self.arb / "app_ko.arb"
        d = json.loads(p.read_text())
        d["@@locale"] = "ja"
        p.write_text(json.dumps(d))
        with self.assertRaisesRegex(g.L10nError, "@@locale"):
            g.generate(self.arb)

    def test_reserved_key_fails(self):
        write_arbs(self.arb, {"locale": "x"})
        with self.assertRaises(g.L10nError):
            g.generate(self.arb)


if __name__ == "__main__":
    unittest.main()
