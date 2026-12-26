"""Read-only source inventory for docs/design/android-flutter-parity.md.

Uses Git objects so both sides can be audited independently of the checkout.
Directives, catalog entries and test names are leads for review, not coverage.
"""

import argparse
import ast
from collections import Counter, defaultdict
from pathlib import Path
import posixpath
import re
import subprocess

ROOT = Path(__file__).resolve().parents[1]
FLUTTER = "147aa2cb0432c69e678ed608d8173fd7db259c33"
NATIVE = "f5ff6210fd80a6afdffde2c94f20c42e42d75217"
ANDROID = ("app/android/app/src", "native")
UI = "app/lib/ui/"
SHELL = "native/feature-shell/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/shell/"
PHONE = "native/feature-phone/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/phoneui/"


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT).decode("utf-8")


def tree(rev, paths, suffixes):
    for line in git("ls-tree", "-r", "-z", rev, "--", *paths).split("\0"):
        if line.endswith(suffixes):
            meta, path = line.split("\t", 1)
            yield path, meta.split()[2]


def sources(files):
    # Request one object at a time. Keep only paths and references in memory.
    with subprocess.Popen(["git", "cat-file", "--batch"], cwd=ROOT,
                          stdin=subprocess.PIPE, stdout=subprocess.PIPE) as proc:
        for path, oid in files.items():
            proc.stdin.write((oid + "\n").encode("ascii"))
            proc.stdin.flush()
            _, kind, size = proc.stdout.readline().split()
            data = proc.stdout.read(int(size))
            if kind != b"blob" or proc.stdout.read(1) != b"\n":
                raise ValueError(path)
            yield path, data.decode("utf-8-sig")
        proc.stdin.close()
        if proc.wait():
            raise RuntimeError("git cat-file failed")


def dart_index(files):
    refs, tests = defaultdict(set), defaultdict(set)
    for path, source in sources(files):
        for directive in re.findall(r"(?m)^\s*(?:import|export|part)\s+([^;]+);", source):
            for link in re.findall(r"""['"]([^'"]+\.dart)['"]""", directive):
                if link.startswith("package:dsh_app/"):
                    target = "app/lib/" + link.split("/", 1)[1]
                else:
                    target = posixpath.normpath(posixpath.join(posixpath.dirname(path), link))
                if target in files:
                    refs[path].add(target)
                    if path.endswith("_test.dart"):
                        tests[target].add(path)

    seen, stack = set(), ["app/lib/main.dart"]
    while stack:
        path = stack.pop()
        if path not in seen:
            seen.add(path)
            stack.extend(refs[path])
    return refs, tests, seen


def catalog(flutter, native):
    def read(path):
        return git("show", flutter + ":" + UI + path + ".dart")

    features = read("features/feature_catalog").split("final featureSections =", 1)[1]
    yield "feature", re.findall(r"id: '([^']+)'", features.split("final _sectionsWithoutAndroid")[0])
    pages = read("settings/index/settings_pages")
    yield "page", [p + "=" + w for p, w in re.findall(
        r"SettingsPageId\.(\w+)\s*=>\s*(?:const\s+)?(\w+)", pages)]
    spots = read("settings/index/spots")
    yield "spot", [key + "=" + owner for key, owner in re.findall(
        r"static final \w+\s*=\s*SettingSpot\(\s*'([^']+)',\s*page: SettingsPageId\.(\w+)", spots)]
    links = re.findall(r"\blinks?: (?:const \[)?'([^']+)'", spots)
    yield "flutter-link", links
    for group, filename in (("route", "NativeMainActivity"), ("host-route", "NativeConversations")):
        source = git("show", native + ":" + SHELL + filename + ".kt")
        yield group, re.findall(r"\bcomposable<(\w+)>", source)
    inbox = git("show", native + ":" + SHELL + "ShellInbox.kt")
    aliases = inbox.split("return when (page) {", 1)[1].split("else ->", 1)[0]
    targets = {name: page for names, page in re.findall(
        r'(?m)^\s*(".*?") -> (\w+)', aliases) for name in re.findall(r'"([^"]+)"', names)}
    phone = git("show", native + ":" + PHONE + "PhoneSettingsHost.kt")
    phone_keys = dict(re.findall(r'(\w+)\("([^"]+)"\)', phone.split("enum class PhonePage")[1].split(";")[0]))
    for destination, key in re.findall(r"(\w+)\(phone = PhonePage\.(\w+)\)", inbox):
        targets[phone_keys[key]] = destination
    yield "native-link", [name + "=" + target for name, target in targets.items()]
    yield "unmatched-link", sorted(set(links) - targets.keys())

    # Parse the required test class literals. Never run code from a historical tree.
    check = ast.parse(git("show", native + ":tooling/check_native_results.py"))
    suites = next(ast.literal_eval(node.value) for node in check.body if isinstance(node, ast.Assign)
                  and any(isinstance(key, ast.Name) and key.id == "SUITES" for key in node.targets))
    for suite, (_, modules) in suites.items():
        yield "ci-" + suite, [module + "/" + name for module, classes in modules.items() for name in classes]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--flutter", default=FLUTTER)
    parser.add_argument("--native", default=NATIVE)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--files", action="store_true", help="emit paths, object IDs and static evidence as TSV")
    mode.add_argument("--catalog", action="store_true", help="emit fixed UI keys and shell routes as TSV")
    args = parser.parse_args()
    flutter, native = (git("rev-parse", "--verify", "--end-of-options", rev + "^{commit}").strip()
                       for rev in (args.flutter, args.native))
    if not args.files:
        for group, values in catalog(flutter, native):
            if not values and group != "unmatched-link":
                raise ValueError("No matches for " + group + ". Check source layout.")
            if args.catalog:
                for value in values:
                    print(group, value, sep="\t")
            else:
                print(group, len(values))
        if args.catalog:
            return

    dart = dict(tree(flutter, ("app/lib", "app/test"), (".dart",)))
    refs, tests, seen = dart_index(dart)
    if args.files:
        print("revision", "path", "blob", "main_import_graph", "direct_test_imports", "direct_imports", sep="\t")
        for path, oid in dart.items():
            print(flutter, path, oid, int(path in seen), ",".join(sorted(tests[path])),
                  ",".join(sorted(refs[path])), sep="\t")
    else:
        print("Flutter", flutter)
        for prefix in (UI, "app/lib/state/", "app/lib/", "app/test/"):
            paths = [p for p in dart if p.startswith(prefix)]
            print(prefix, len(paths), "graph", sum(p in seen for p in paths),
                  "directly imported by tests", sum(bool(tests[p]) for p in paths))
        print("app/test/**/*_test.dart", sum(p.startswith("app/test/") and p.endswith("_test.dart") for p in dart))
        for folder, count in sorted(Counter(posixpath.dirname(p[len(UI):]) for p in dart if p.startswith(UI)).items()):
            print(folder, count)

    for rev in (flutter, native):
        paths = dict(tree(rev, ANDROID, (".kt", ".java")))
        if args.files:
            for path, oid in paths.items():
                print(rev, path, oid, "-", "-", "-", sep="\t")
        else:
            print("Android", rev, len(paths))
            counts = Counter(p.split("/src/")[0] + "/" + p.split("/src/")[1].split("/")[0] for p in paths)
            for module, count in sorted(counts.items()):
                print(module, count)


if __name__ == "__main__":
    main()
