import hashlib
import json
from pathlib import Path
from random import Random
import shutil
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZIP_DEFLATED, ZipFile

import apk_delta
import pocket_delta_release as release

BASE_TAG = "v2.1.1+12181200"
TARGET_TAG = "v2.1.2+12181250"
REPO = "KouzakiUmi/dsh-pocket"


def archive(path, main, suffix):
    with ZipFile(path, "w", compression=ZIP_DEFLATED) as apk:
        apk.writestr("assets/runtime/arm64.tar.zst", main)
        apk.writestr("assets/flutter_assets/config.json", suffix)
    # Treat these opaque bytes as signed payload bytes, not just ZIP entries.
    with path.open("ab") as apk:
        apk.write(suffix)


def official(tag, path):
    return {
        "draft": False, "prerelease": False, "tag_name": tag,
        "assets": [{
            "name": release.apk_name(tag), "size": path.stat().st_size,
            "digest": f"sha256:{hashlib.sha256(path.read_bytes()).hexdigest()}",
        }],
    }


class PocketDeltaReleaseTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.base = self.root / "old.apk"
        self.target = self.root / "new.apk"
        self.output = self.root / "deltas"
        self.payload = Random(704).randbytes(16384)
        archive(self.base, self.payload, b"older")
        archive(self.target, self.payload, b"newer")

    def fake_gh(self, stable, releases, base=None):
        def run(*args, timeout=60):
            if args == ("api", f"repos/{REPO}/releases/latest"):
                return json.dumps(stable)
            if args == ("api", f"repos/{REPO}/releases?per_page=30"):
                return json.dumps(releases)
            if args[:2] == ("release", "download"):
                dst = Path(args[args.index("--dir") + 1]) / args[args.index("--pattern") + 1]
                shutil.copyfile(base or self.base, dst)
                return ""
            raise AssertionError(args)
        return run

    def test_staged_manifest_round_trips_exact_signed_bytes(self):
        base = official(BASE_TAG, self.base)
        target = official(TARGET_TAG, self.target)
        with patch.object(release, "gh", self.fake_gh(target, [base, target])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        metadata = json.loads((self.output / release.MANIFEST).read_text())
        digest = lambda path: hashlib.sha256(path.read_bytes()).hexdigest()
        self.assertEqual(metadata["schema"], 1)
        self.assertEqual(metadata["tag"], TARGET_TAG)
        self.assertEqual(metadata["sha256"], digest(self.target))
        self.assertEqual(len(metadata["patches"]), 1)
        asset, = metadata["patches"]
        self.assertEqual(asset["from"], digest(self.base))
        actual = self.output / asset["name"]
        self.assertEqual(asset["name"], f"dsh-pocket-from-{asset['from']}-arm64.dshdelta")
        self.assertEqual(asset["size"], actual.stat().st_size)
        self.assertEqual(asset["sha256"], digest(actual))
        result = self.root / "reconstructed.apk"
        apk_delta.apply(self.base, actual, result)
        self.assertEqual(result.read_bytes(), self.target.read_bytes())

    def test_large_patch_is_not_advertised(self):
        archive(self.target, Random(389).randbytes(16384), b"no reusable bytes")
        base = official(BASE_TAG, self.base)
        target = official(TARGET_TAG, self.target)
        with patch.object(release, "gh", self.fake_gh(target, [base])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        self.assertEqual(list(self.output.iterdir()), [])

    def test_bad_base_digest_is_not_advertised(self):
        base = official(BASE_TAG, self.base)
        with self.base.open("r+b") as apk:
            apk.write(b"X")
        target = official(TARGET_TAG, self.target)
        with patch.object(release, "gh", self.fake_gh(target, [base])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        self.assertEqual(list(self.output.iterdir()), [])

    def test_target_must_match_github_even_with_valid_apk(self):
        target = official(TARGET_TAG, self.target)
        with patch.object(release, "gh", self.fake_gh(target, [])):
            with self.assertRaisesRegex(ValueError, "not the canonical"):
                release.stage(REPO, TARGET_TAG, self.base, self.output)
        self.assertFalse(self.output.exists())

    def test_previous_only_two_older_single_apk_stables(self):
        older = official("v2.1.0+12181000", self.base)
        base = official(BASE_TAG, self.base)
        newer = official("v2.1.3+12181300", self.base)
        draft = official("v2.1.1+12181248", self.base)
        draft["draft"] = True
        preview = official("v2.1.1+12181249", self.base)
        preview["prerelease"] = True
        extra = official("v2.1.1+12181246", self.base)
        extra["assets"].append({"name": "other.bin"})
        oldest = official("v2.0.9+12170100", self.base)
        candidates = [older, oldest, draft, {}, newer, preview, base, extra, {}]
        self.assertEqual([tag for tag, _ in release.previous(candidates, TARGET_TAG)],
                         [BASE_TAG, older["tag_name"]])

    def test_superseded_release_does_not_stage(self):
        current = official(BASE_TAG, self.base)
        with patch.object(release, "gh", self.fake_gh(current, [])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        self.assertFalse(self.output.exists())


if __name__ == "__main__":
    unittest.main()
