import hashlib
import json
from pathlib import Path
from random import Random
import shutil
import subprocess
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


_DEFAULT = object()


def official(tag, path, *, url=_DEFAULT, body="## Notes\n- 本机原生读取开关", name=None, published_at="2026-12-20T09:00:00Z"):
    asset_name = release.apk_name(tag)
    return {
        "draft": False, "prerelease": False, "tag_name": tag,
        "name": name or f"DSH Pocket {tag}", "body": body, "published_at": published_at,
        "extra_release_field": "drop-me",
        "assets": [{
            "name": asset_name, "size": path.stat().st_size,
            "digest": f"sha256:{hashlib.sha256(path.read_bytes()).hexdigest()}",
            "browser_download_url": (
                f"https://github.com/{REPO}/releases/download/{tag.replace('+', '%2B')}/{asset_name}"
                if url is _DEFAULT else url
            ),
            "extra_asset_field": "drop-me",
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
        snapshot = json.loads((self.output / release.RELEASE_SNAPSHOT).read_text(encoding="utf-8"))
        self.assertEqual(set(snapshot.keys()),
                         {"draft", "prerelease", "tag_name", "name", "body", "published_at", "assets"})
        self.assertEqual(snapshot["tag_name"], TARGET_TAG)
        self.assertEqual(snapshot["draft"], False)
        self.assertEqual(snapshot["prerelease"], False)
        self.assertEqual(snapshot["name"], target["name"])
        self.assertEqual(snapshot["body"], target["body"])
        self.assertEqual(snapshot["published_at"], target["published_at"])
        self.assertEqual(len(snapshot["assets"]), 1)
        snap_asset, = snapshot["assets"]
        self.assertEqual(set(snap_asset.keys()), {"name", "size", "digest", "browser_download_url"})
        self.assertEqual(snap_asset["browser_download_url"], target["assets"][0]["browser_download_url"])

    def test_large_patch_is_not_advertised(self):
        archive(self.target, Random(389).randbytes(16384), b"no reusable bytes")
        base = official(BASE_TAG, self.base)
        target = official(TARGET_TAG, self.target)
        with patch.object(release, "gh", self.fake_gh(target, [base])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        self.assertEqual([p.name for p in self.output.iterdir()], [release.RELEASE_SNAPSHOT])

    def test_release_snapshot_survives_unavailable_patch_history(self):
        target = official(TARGET_TAG, self.target)
        for i, history in enumerate([subprocess.TimeoutExpired("gh", 60), "{}", "not json"]):
            out = self.root / f"history-{i}"
            with patch.object(release, "gh", side_effect=[json.dumps(target), history]):
                release.stage(REPO, TARGET_TAG, self.target, out)
            self.assertEqual([p.name for p in out.iterdir()], [release.RELEASE_SNAPSHOT])
            self.assertEqual(json.loads((out / release.RELEASE_SNAPSHOT).read_text())["tag_name"], TARGET_TAG)

    def test_bad_base_digest_is_not_advertised(self):
        base = official(BASE_TAG, self.base)
        with self.base.open("r+b") as apk:
            apk.write(b"X")
        target = official(TARGET_TAG, self.target)
        with patch.object(release, "gh", self.fake_gh(target, [base])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        self.assertEqual([p.name for p in self.output.iterdir()], [release.RELEASE_SNAPSHOT])

    def test_release_snapshot_accepts_literal_plus_and_rejects_bad_urls(self):
        asset_name = release.apk_name(TARGET_TAG)
        literal_url = f"https://github.com/{REPO}/releases/download/{TARGET_TAG}/{asset_name}"
        target = official(TARGET_TAG, self.target, url=literal_url)
        with patch.object(release, "gh", self.fake_gh(target, [])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        snapshot = json.loads((self.output / release.RELEASE_SNAPSHOT).read_text(encoding="utf-8"))
        self.assertEqual(snapshot["assets"][0]["browser_download_url"], literal_url)
        self.assertFalse((self.output / release.MANIFEST).exists())

        bad_urls = [
            None,
            "",
            f"http://github.com/{REPO}/releases/download/{TARGET_TAG}/{asset_name}",
            f"https://github.com/other/repo/releases/download/{TARGET_TAG}/{asset_name}",
            f"https://github.com/{REPO}/releases/download/{BASE_TAG}/{asset_name}",
            f"https://github.com/{REPO}/releases/download/{TARGET_TAG}/other.apk",
            f"{literal_url}?extra=1",
            f"{literal_url}#frag",
        ]
        for bad in bad_urls:
            out = self.root / "bad-out"
            with patch.object(release, "gh", self.fake_gh(official(TARGET_TAG, self.target, url=bad), [])):
                with self.assertRaisesRegex(ValueError, "download URL"):
                    release.stage(REPO, TARGET_TAG, self.target, out)
            self.assertFalse(out.exists())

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

    def test_snapshot_only_writes_release_snapshot_without_history_or_downloads(self):
        target = official(TARGET_TAG, self.target)
        calls = []

        def fake_gh(*args, timeout=60):
            calls.append(args)
            if args == ("api", f"repos/{REPO}/releases/latest"):
                return json.dumps(target)
            raise AssertionError(f"Unexpected gh call in snapshot-only mode: {args}")

        argv = [
            "pocket_delta_release.py", "--repo", REPO, "--tag", TARGET_TAG,
            "--apk", str(self.target), "--out", str(self.output), "--snapshot-only",
        ]
        with patch.object(release, "gh", fake_gh), patch("sys.argv", argv):
            release.main()
        self.assertEqual(calls, [("api", f"repos/{REPO}/releases/latest")])
        self.assertEqual([p.name for p in self.output.iterdir()], [release.RELEASE_SNAPSHOT])
        self.assertEqual(json.loads((self.output / release.RELEASE_SNAPSHOT).read_text(encoding="utf-8"))["tag_name"],
                         TARGET_TAG)

    def test_superseded_release_does_not_stage(self):
        current = official(BASE_TAG, self.base)
        with patch.object(release, "gh", self.fake_gh(current, [])):
            release.stage(REPO, TARGET_TAG, self.target, self.output)
        self.assertFalse(self.output.exists())


if __name__ == "__main__":
    unittest.main()
