#!/usr/bin/env python3
"""Build-time generator: Flutter .arb (6 locales) -> strongly typed Kotlin accessors.

Source of truth: app/lib/l10n/app_{zh,en,ja,ko,ru,es}.arb (zh is the template).
Output package: io.github.kouzakiumi.dsh_pocket.core.platform.l10n

Layout (keeps every class far below the 64K constant-pool / 64KB method limits
and never loads the whole library):
  * Keys are sorted and cut into shards of SHARD_SIZE messages.
  * L10nStrings<Loc><NNN>.kt  internal object per (locale, shard): the texts.
  * L10nAccessors<NNN>.kt     public extension members on L10n per shard
                              (one locale dispatch per static shard or formatted message).
  * L10nManifest.kt           key count, input digest, shard count.
Only the shard classes that are actually touched are loaded.

Commands:
  pocket_l10n.py generate --arb-dir DIR --out DIR   write sources (stale files removed)
  pocket_l10n.py check    --arb-dir DIR [--out DIR] consistency check; with --out
                                                    also verifies output is up to date
No timestamps or absolute paths are emitted: output is byte-reproducible.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import sys
from dataclasses import dataclass
from pathlib import Path
from xml.sax.saxutils import escape

PACKAGE = "io.github.kouzakiumi.dsh_pocket.core.platform.l10n"
TEMPLATE = "zh"
LOCALES = ["zh", "en", "ja", "ko", "ru", "es"]
LOCALE_ENUM = {l: l.capitalize() for l in LOCALES}  # Zh, En, ...
SHARD_SIZE = 128
MAX_UTF8_CONST = 60000  # JVM CONSTANT_Utf8 limit is 65535
RESERVED_MEMBERS = {"locale", "equals", "hashCode", "toString", "copy", "component1"}
KOTLIN_HARD_KEYWORDS = {
    "as", "break", "class", "continue", "do", "else", "false", "for", "fun", "if", "in",
    "interface", "is", "null", "object", "package", "return", "super", "this", "throw",
    "true", "try", "typealias", "typeof", "val", "var", "when", "while",
}
ARG_START = re.compile(r"\s*[A-Za-z_][A-Za-z0-9_]*\s*[,}]")
KEY_RE = re.compile(r"[A-Za-z][A-Za-z0-9_]*$")


class L10nError(Exception):
    pass


# ---------------------------------------------------------------- ICU parsing
@dataclass
class Text:
    value: str


@dataclass
class Arg:
    name: str


@dataclass
class Choice:
    name: str
    kind: str  # plural | select
    cases: list  # [(selector, [nodes])]


def parse_message(src: str, key: str = "?"):
    """Parse the ICU subset Flutter gen-l10n accepts (relax-syntax, no apostrophe quoting)."""
    pos = 0

    def fail(msg):
        raise L10nError(f"{key}: {msg} at {pos} in {src!r}")

    def parse_nodes(until_brace: bool):
        nonlocal pos
        nodes, buf = [], []
        while pos < len(src):
            c = src[pos]
            if c == "{" and not ARG_START.match(src, pos + 1):
                buf.append(c)  # relax-syntax: a brace that opens no argument is literal text
                pos += 1
            elif c == "{":
                if buf:
                    nodes.append(Text("".join(buf)))
                    buf = []
                pos += 1
                nodes.append(parse_arg())
            elif c == "}":
                if not until_brace:
                    buf.append(c)  # relax-syntax: stray } is literal
                    pos += 1
                    continue
                break
            else:
                buf.append(c)
                pos += 1
        else:
            if until_brace:
                fail("missing }")
        if buf:
            nodes.append(Text("".join(buf)))
        return nodes

    def skip_ws():
        nonlocal pos
        while pos < len(src) and src[pos].isspace():
            pos += 1

    def parse_arg():
        nonlocal pos
        m = re.compile(r"\s*([A-Za-z_][A-Za-z0-9_]*)\s*").match(src, pos)
        if not m:
            fail("bad argument name")
        name = m.group(1)
        pos = m.end()
        if pos < len(src) and src[pos] == "}":
            pos += 1
            return Arg(name)
        if src[pos : pos + 1] != ",":
            fail("expected , or }")
        pos += 1
        m = re.compile(r"\s*(plural|select)\s*,").match(src, pos)
        if not m:
            fail("unsupported argument type")
        kind = m.group(1)
        pos = m.end()
        cases = []
        while True:
            skip_ws()
            if pos >= len(src):
                fail("missing }")
            if src[pos] == "}":
                pos += 1
                break
            m = re.compile(r"(=\d+|[^\s{}]+)\s*\{").match(src, pos)
            if not m:
                fail("bad case")
            pos = m.end()
            body = parse_nodes(True)
            pos += 1  # closing }
            cases.append((m.group(1), body))
        if not any(sel == "other" for sel, _ in cases):
            fail(f"{kind} without other")
        return Choice(name, kind, cases)

    nodes = parse_nodes(False)
    return nodes


def collect_args(nodes, out=None):
    """name -> 'plural' | 'select' | 'plain' (strongest usage wins)."""
    out = {} if out is None else out
    rank = {"plain": 0, "select": 1, "plural": 2}
    for n in nodes:
        if isinstance(n, Arg):
            out.setdefault(n.name, "plain")
        elif isinstance(n, Choice):
            if rank[n.kind] > rank.get(out.get(n.name, "plain"), 0) or n.name not in out:
                out[n.name] = n.kind
            for _, body in n.cases:
                collect_args(body, out)
    return out


# ------------------------------------------------------------------- loading
@dataclass
class Placeholder:
    name: str
    kt_type: str  # String | Long | Double | Any
    decimal: bool


def load_arb(path: Path):
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError) as e:
        raise L10nError(f"{path}: {e}")
    msgs = {k: v for k, v in data.items() if not k.startswith("@")}
    meta = {k[1:]: v for k, v in data.items() if k.startswith("@") and k != "@@locale"}
    for k, v in msgs.items():
        if not isinstance(v, str):
            raise L10nError(f"{path.name}: {k} is not a string")
    return data.get("@@locale"), msgs, meta


_TYPE = {"String": "String", "int": "Long", "num": "Double", "double": "Double", "Object": "Any", "DateTime": "Any"}


def build_placeholders(key, tmpl_nodes, meta):
    used = collect_args(tmpl_nodes)
    declared = (meta or {}).get("placeholders") or {}
    order = list(declared) + [a for a in used if a not in declared]
    result = []
    for name in order:
        spec = declared.get(name, {})
        t = spec.get("type")
        if t is None:
            t = {"plural": "int", "select": "String"}.get(used.get(name, "plain"), "String")
        if t not in _TYPE:
            raise L10nError(f"{key}: unsupported placeholder type {t} for {name}")
        fmt = spec.get("format")
        if fmt not in (None, "decimalPattern"):
            raise L10nError(f"{key}: unsupported placeholder format {fmt}")
        result.append(Placeholder(name, _TYPE[t], fmt == "decimalPattern"))
    return result


def load_all(arb_dir: Path):
    """Return (keys sorted, {locale: {key: nodes}}, {key: [Placeholder]}, digest). Raises on any inconsistency."""
    loaded = {}
    h = hashlib.sha256()
    for loc in LOCALES:
        p = arb_dir / f"app_{loc}.arb"
        h.update(p.name.encode() + b"\0" + p.read_bytes() + b"\0")
        locale_tag, msgs, meta = load_arb(p)
        if locale_tag != loc:
            raise L10nError(f"{p.name}: @@locale is {locale_tag!r}, expected {loc!r}")
        loaded[loc] = (msgs, meta)
    t_msgs, t_meta = loaded[TEMPLATE]
    errors = []
    keys = sorted(t_msgs)
    for k in keys:
        if not KEY_RE.match(k):
            errors.append(f"{k}: not a valid Kotlin identifier")
        if k in RESERVED_MEMBERS:
            errors.append(f"{k}: reserved member name")
    for loc in LOCALES:
        if loc == TEMPLATE:
            continue
        ks = set(loaded[loc][0])
        for k in sorted(set(t_msgs) - ks):
            errors.append(f"{loc}: missing key {k}")
        for k in sorted(ks - set(t_msgs)):
            errors.append(f"{loc}: extra key {k}")
    parsed, placeholders = {}, {}
    for loc in LOCALES:
        parsed[loc] = {}
        for k, v in loaded[loc][0].items():
            if k not in t_msgs:
                continue
            try:
                parsed[loc][k] = parse_message(v, f"{loc}.{k}")
            except L10nError as e:
                errors.append(str(e))
    for k in keys:
        if k not in parsed[TEMPLATE]:
            continue
        try:
            phs = build_placeholders(k, parsed[TEMPLATE][k], t_meta.get(k))
        except L10nError as e:
            errors.append(str(e))
            continue
        placeholders[k] = phs
        names = {p.name for p in phs}
        for loc in LOCALES:
            if k in parsed[loc]:
                extra = set(collect_args(parsed[loc][k])) - names
                if extra:
                    errors.append(f"{loc}.{k}: placeholders {sorted(extra)} not declared by template")
                # a locale that drops all text of a declared plural/select category is fine; only
                # numeric/select usage must agree in kind:
                kinds = collect_args(parsed[loc][k])
                tk = collect_args(parsed[TEMPLATE][k])
                for n, kind in kinds.items():
                    if n in tk and kind != "plain" and tk[n] != "plain" and tk[n] != kind:
                        errors.append(f"{loc}.{k}: {n} is {kind} but template uses {tk[n]}")
                    if kind == "plural" and n in names:
                        ph = next(p for p in phs if p.name == n)
                        if ph.kt_type not in ("Long", "Double"):
                            errors.append(f"{loc}.{k}: plural argument {n} must be numeric")
    for loc in LOCALES:
        for k, v in loaded[loc][0].items():
            if len(v.encode("utf-8")) > MAX_UTF8_CONST:
                errors.append(f"{loc}.{k}: message too long for a JVM constant")
    if errors:
        raise L10nError("\n".join(errors[:200]) + (f"\n... {len(errors)} problems" if len(errors) > 200 else ""))
    return keys, parsed, placeholders, h.hexdigest()


# ------------------------------------------------------------------- codegen
def kt_ident(name: str) -> str:
    return f"`{name}`" if name in KOTLIN_HARD_KEYWORDS else name


def kt_escape(s: str) -> str:
    out = []
    for ch in s:
        o = ord(ch)
        if ch == "\\":
            out.append("\\\\")
        elif ch == '"':
            out.append('\\"')
        elif ch == "$":
            out.append("\\$")
        elif ch == "\n":
            out.append("\\n")
        elif ch == "\r":
            out.append("\\r")
        elif ch == "\t":
            out.append("\\t")
        elif o < 0x20 or o == 0x7F or 0xD800 <= o <= 0xDFFF or o in (0x2028, 0x2029, 0xFEFF):
            out.append(f"\\u{o:04X}")
        else:
            out.append(ch)
    return "".join(out)


def kt_string(s: str) -> str:
    return '"' + kt_escape(s) + '"'


def _arg_expr(name, ph_by_name, loc):
    ph = ph_by_name[name]
    ident = kt_ident(name)
    if ph.decimal:
        return f"L10nFormat.decimal(L10nLocale.{LOCALE_ENUM[loc]}, {ident})"
    return ident


def _numeric_lit(ph, n):
    return f"{n}L" if ph.kt_type == "Long" else f"{n}.0"


def render_nodes(nodes, ph_by_name, loc) -> str:
    """Kotlin expression (string template body, without surrounding quotes)."""
    out = []
    for n in nodes:
        if isinstance(n, Text):
            out.append(kt_escape(n.value))
        elif isinstance(n, Arg):
            ph = ph_by_name[n.name]
            out.append("${" + _arg_expr(n.name, ph_by_name, loc) + "}")
        else:
            out.append("${" + render_choice(n, ph_by_name, loc) + "}")
    return "".join(out)


def render_choice(c: Choice, ph_by_name, loc) -> str:
    ph = ph_by_name[c.name]
    ident = kt_ident(c.name)
    other = next(b for s, b in c.cases if s == "other")
    arms = []
    if c.kind == "select":
        for sel, body in c.cases:
            if sel != "other":
                arms.append(f'{kt_string(sel)} -> "{render_nodes(body, ph_by_name, loc)}"')
        arms.append(f'else -> "{render_nodes(other, ph_by_name, loc)}"')
        return f"when ({ident}) {{ " + "; ".join(arms) + " }"
    if ph.kt_type not in ("Long", "Double"):
        raise L10nError(f"plural argument {c.name} is not numeric")
    for sel, body in c.cases:
        if sel.startswith("="):
            arms.append(f'{ident} == {_numeric_lit(ph, int(sel[1:]))} -> "{render_nodes(body, ph_by_name, loc)}"')
    cat = f"L10nRules.category(L10nLocale.{LOCALE_ENUM[loc]}, {ident})"
    for sel, body in c.cases:
        if sel in ("zero", "one", "two", "few", "many"):
            arms.append(f'{cat} == L10nCategory.{sel.capitalize()} -> "{render_nodes(body, ph_by_name, loc)}"')
        elif sel != "other" and not sel.startswith("="):
            raise L10nError(f"unknown plural selector {sel}")
    arms.append(f'else -> "{render_nodes(other, ph_by_name, loc)}"')
    return "when { " + "; ".join(arms) + " }"


HEADER = (
    "// GENERATED by tooling/pocket-l10n/pocket_l10n.py from app/lib/l10n/app_*.arb. DO NOT EDIT.\n"
    "@file:Suppress(\"UNUSED_PARAMETER\", \"UNUSED_VARIABLE\", \"RedundantVisibilityModifier\", \"ktlint\")\n\n"
    f"package {PACKAGE}\n\n"
)


def params_decl(phs):
    return ", ".join(f"{kt_ident(p.name)}: {p.kt_type}" for p in phs)


def params_call(phs):
    return ", ".join(kt_ident(p.name) for p in phs)


def gen_locale_shard(loc, idx, keys, parsed, placeholders) -> str:
    cls = f"L10nStrings{LOCALE_ENUM[loc]}{idx:03d}"
    lines = [HEADER + f"internal object {cls} {{"]
    # One array per locale/shard avoids a getter and field per literal per language.
    literals = []
    for k in keys:
        phs = placeholders[k]
        by = {p.name: p for p in phs}
        body = render_nodes(parsed[loc][k], by, loc)
        if phs:
            lines.append(f'    fun {kt_ident(k)}({params_decl(phs)}): String = "{body}"')
        else:
            literals.append(f'        "{body}",')
    if literals:
        lines.extend(["    val literals = arrayOf(", *literals, "    )"])
    lines.append("}\n")
    return "\n".join(lines)


def gen_accessors(idx, keys, placeholders) -> str:
    lines = [HEADER.rstrip("\n") + "\n"]
    if any(not placeholders[k] for k in keys):
        lines.append(f"private fun L10n.literal{idx:03d}(index: Int): String = when (locale) {{")
        for loc in LOCALES:
            name = LOCALE_ENUM[loc]
            lines.append(f"    L10nLocale.{name} -> L10nStrings{name}{idx:03d}.literals[index]")
        lines.append("}")
    index = 0
    for k in keys:
        phs = placeholders[k]
        ident = kt_ident(k)
        if not phs:
            lines.append(f"val L10n.{ident}: String get() = literal{idx:03d}({index})")
            index += 1
            continue
        lines.append(f"fun L10n.{ident}({params_decl(phs)}): String = when (this.locale) {{")
        for loc in LOCALES:
            name = LOCALE_ENUM[loc]
            lines.append(f"    L10nLocale.{name} -> L10nStrings{name}{idx:03d}.{ident}({params_call(phs)})")
        lines.append("}")
    return "\n".join(lines) + "\n"


def generate(arb_dir: Path):
    """Return {relative filename: content}."""
    keys, parsed, placeholders, digest = load_all(arb_dir)
    files = {}
    shards = [keys[i : i + SHARD_SIZE] for i in range(0, len(keys), SHARD_SIZE)]
    for idx, shard in enumerate(shards):
        files[f"L10nAccessors{idx:03d}.kt"] = gen_accessors(idx, shard, placeholders)
        for loc in LOCALES:
            files[f"L10nStrings{LOCALE_ENUM[loc]}{idx:03d}.kt"] = gen_locale_shard(loc, idx, shard, parsed, placeholders)
    files["L10nManifest.kt"] = (
        HEADER
        + "object L10nManifest {\n"
        + f"    const val KEY_COUNT: Int = {len(keys)}\n"
        + f"    const val SHARD_COUNT: Int = {len(shards)}\n"
        + f"    const val SHARD_SIZE: Int = {SHARD_SIZE}\n"
        + f'    const val SOURCE_SHA256: String = "{digest}"\n'
        + "}\n"
    )
    return files


def write_files(files, out: Path):
    out.mkdir(parents=True, exist_ok=True)
    for old in out.glob("L10n*.kt"):
        if old.name not in files:
            old.unlink()
    for name, text in files.items():
        p = out / name
        data = text.encode("utf-8")
        if not p.exists() or p.read_bytes() != data:
            p.write_bytes(data)


def diff_files(files, out: Path):
    problems = []
    existing = {p.name for p in out.glob("L10n*.kt")} if out.is_dir() else set()
    for n in sorted(set(files) - existing):
        problems.append(f"missing {n}")
    for n in sorted(existing - set(files)):
        problems.append(f"stale {n}")
    for n in sorted(set(files) & existing):
        if (out / n).read_bytes() != files[n].encode("utf-8"):
            problems.append(f"outdated {n}")
    return problems


def android_labels(arb_dir: Path, out: Path):
    """System UI needs plain Android resources before any app process is running."""
    labels = {"shell_tile_new_chat": "commonNewChat"}
    for locale in LOCALES:
        data = json.loads((arb_dir / f"app_{locale}.arb").read_text(encoding="utf-8"))
        rows = ["<resources>"]
        for name, key in labels.items():
            value = data.get(key)
            if not isinstance(value, str) or not value.strip() or "{" in value:
                raise L10nError(f"{locale}: missing or non-literal Android label {key}")
            literal = escape(value.replace("\\", "\\\\").replace('"', '\\"'))
            rows.append(f'    <string name="{name}" formatted="false">"{literal}"</string>')
        rows.append("</resources>")
        folder = out / ("values" if locale == "en" else f"values-{locale}")
        folder.mkdir(parents=True, exist_ok=True)
        (folder / "shell_labels.xml").write_text("\n".join(rows) + "\n", encoding="utf-8")


def main(argv=None) -> int:
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = ap.add_subparsers(dest="cmd", required=True)
    labels = sub.add_parser("android-labels")
    labels.add_argument("--arb-dir", required=True, type=Path)
    labels.add_argument("--out", required=True, type=Path)
    g = sub.add_parser("generate")
    g.add_argument("--arb-dir", required=True, type=Path)
    g.add_argument("--out", required=True, type=Path)
    c = sub.add_parser("check")
    c.add_argument("--arb-dir", required=True, type=Path)
    c.add_argument("--out", type=Path)
    a = ap.parse_args(argv)
    try:
        if a.cmd == "android-labels":
            android_labels(a.arb_dir, a.out)
            return 0
        if a.cmd == "check" and a.out is None:
            load_all(a.arb_dir)
            print("l10n consistency OK")
            return 0
        files = generate(a.arb_dir)
        if a.cmd == "generate":
            write_files(files, a.out)
            print(f"generated {len(files)} files")
            return 0
        problems = diff_files(files, a.out)
        if problems:
            print("generated l10n is out of date:\n  " + "\n  ".join(problems[:50]), file=sys.stderr)
            return 1
        print("l10n consistency and output OK")
        return 0
    except L10nError as e:
        print(f"l10n error:\n{e}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
