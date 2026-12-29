"""Verify Android's pinned WebBootModule entry matches the locked DSH frontend."""
import base64
import hashlib
import os
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2]
BOOT_MODULE = ROOT / "native/feature-settings/src/main/kotlin/io/github/kouzakiumi/dsh_pocket/settings/WebBootModule.kt"
ENTRY_TAG_RE = re.compile(r'<script type="module" crossorigin src="\./(assets/index-[^"]+\.js)"></script>')
CONST_RE = re.compile(r'private const val (\w+)\s*=\s*"(assets/index-[^"]+\.js)"')
MAP_ENTRY_RE = re.compile(r'(?:(\w+)|"(assets/index-[^"]+\.js)")\s+to\s+"([A-Za-z0-9+/=]{44})"')
UPLOAD_SET_RE = re.compile(r'private val uploadEntries\s*=\s*setOf\(([^)]*)\)')
CORDIS_EVAL = 'new Function("ctx","expr",`\n  with (ctx) {\n    return eval(expr)\n  }\n`)'


def parse_boot_module(source: str):
    consts = dict(CONST_RE.findall(source))
    entries = {}
    for const_name, literal_path, digest in MAP_ENTRY_RE.findall(source):
        path = consts[const_name] if const_name else literal_path
        entries[path] = digest
    upload_match = UPLOAD_SET_RE.search(source)
    uploads = set()
    if upload_match:
        for token in upload_match.group(1).split(","):
            token = token.strip()
            if not token:
                continue
            if token.startswith('"') and token.endswith('"'):
                uploads.add(token[1:-1])
            elif token in consts:
                uploads.add(consts[token])
    return entries, uploads


class WebBootModulePinTest(unittest.TestCase):
    def test_locked_frontend_entry_is_pinned_and_deferrable(self):
        prefix = Path(os.environ["DSH_PREFIX"])
        frontend = prefix / "node_modules/@deepseek-ai/dsh-web-frontend/dist"
        html = (frontend / "index.html").read_text(encoding="utf-8")
        matches = ENTRY_TAG_RE.findall(html)
        self.assertEqual(len(matches), 1, f"Expected one module entry in index.html, found {matches}")
        entry_path = matches[0]
        bundle_bytes = (frontend / entry_path).read_bytes()
        digest = base64.b64encode(hashlib.sha256(bundle_bytes).digest()).decode("ascii")

        entries, uploads = parse_boot_module(BOOT_MODULE.read_text(encoding="utf-8"))
        self.assertIn(entry_path, entries, f"{entry_path} is missing from WebBootModule.kt webEntries")
        self.assertEqual(entries[entry_path], digest, f"SHA-256 mismatch for {entry_path} in WebBootModule.kt")

        bundle_text = bundle_bytes.decode("utf-8")
        self.assertEqual(
            bundle_text.count(CORDIS_EVAL),
            1,
            f"Expected exactly one eager Cordis evaluator in {entry_path}",
        )

        upload_client = prefix / "node_modules/@deepseek-ai/dsh-client-file-upload/lib/client.js"
        if upload_client.is_file() and "__DSH_FILE_UPLOAD__" in upload_client.read_text(encoding="utf-8"):
            self.assertIn(
                entry_path,
                uploads,
                f"{entry_path} uses __DSH_FILE_UPLOAD__ and must be in WebBootModule.kt uploadEntries",
            )


if __name__ == "__main__":
    unittest.main()
