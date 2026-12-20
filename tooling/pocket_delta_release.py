#!/usr/bin/env python3
"""Stage the Pocket release snapshot and optional patches from already published signed APKs.

The stable Release remains the authority on the target APK, and never gains
another asset. The sidecar is uploaded separately as a non-latest prerelease.
"""
import argparse
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile

import apk_delta

TAG = re.compile(r"v(0|[1-9]\d*)\.(0|[1-9]\d*)\.(0|[1-9]\d*)\+([1-9]\d*)\Z", re.ASCII)
DIGEST = re.compile(r"sha256:([0-9a-f]{64})\Z")
MANIFEST = "pocket-delta.json"
RELEASE_SNAPSHOT = "pocket-release.json"


def tag_key(tag):
    match = TAG.fullmatch(tag)
    if not match:
        raise ValueError(f"Invalid Pocket stable tag: {tag}")
    return tuple(map(int, match.groups()))


def apk_name(tag):
    tag_key(tag)
    return f"dsh-pocket-{tag[1:].split('+')[0]}-arm64.apk"


def assets_for(release):
    """Accept only the public single-APK contract, never drafts or sidecars."""
    tag = release.get("tag_name")
    if (not isinstance(tag, str) or not TAG.fullmatch(tag)
            or release.get("draft") is not False or release.get("prerelease") is not False):
        return None
    assets = release.get("assets")
    if not isinstance(assets, list) or len(assets) != 1 or not isinstance(assets[0], dict):
        return None
    asset = assets[0]
    size = asset.get("size")
    digest = DIGEST.fullmatch(str(asset.get("digest")))
    if asset.get("name") != apk_name(tag) or type(size) is not int or size <= 0 or not digest:
        return None
    return asset["name"], size, digest[1]


def matching_apk(path, asset):
    return path.stat().st_size == asset[1] and apk_delta.sha256(path).hex() == asset[2]


def previous(releases, target, limit=2):
    eligible = {item.get("tag_name"): assets_for(item) for item in releases
                if isinstance(item, dict) and isinstance(item.get("tag_name"), str)}
    return sorted(
        ((tag, asset) for tag, asset in eligible.items()
         if asset is not None and tag_key(tag) < tag_key(target)),
        key=lambda row: tag_key(row[0]),
        reverse=True,
    )[:limit]


def build_patch(base, base_asset, target, target_sha256, output):
    """Generate and verify before advertising metadata. Large deltas are discarded."""
    if not matching_apk(base, base_asset):
        raise ValueError("Base APK doesn't match its official release digest and size")
    from_sha256 = base_asset[2]
    if from_sha256 == target_sha256:
        return None
    name = f"dsh-pocket-from-{from_sha256}-arm64.dshdelta"
    patch = output / name
    apk_delta.make(base, target, patch)   # Performs a full, checksum-verified reconstruction.
    size = patch.stat().st_size
    if size * 5 >= target.stat().st_size * 3:
        patch.unlink()
        return None
    return {"name": name, "from": from_sha256, "sha256": apk_delta.sha256(patch).hex(), "size": size}


def manifest(tag, target_sha256, patches):
    return {"schema": 1, "tag": tag, "sha256": target_sha256, "patches": patches}


def valid_asset_url(repo, tag, name, url):
    if not isinstance(url, str):
        return False
    return url in {
        f"https://github.com/{repo}/releases/download/{tag}/{name}",
        f"https://github.com/{repo}/releases/download/{tag.replace('+', '%2B')}/{name}",
    }


def release_snapshot(repo, stable, target):
    tag = stable["tag_name"]
    name, size, digest = target
    url = stable["assets"][0].get("browser_download_url")
    if not valid_asset_url(repo, tag, name, url):
        raise ValueError("Published APK download URL does not match canonical release asset")
    return {
        "draft": stable["draft"],
        "prerelease": stable["prerelease"],
        "tag_name": tag,
        "name": stable.get("name"),
        "body": stable.get("body"),
        "published_at": stable.get("published_at"),
        "assets": [{
            "name": name,
            "size": size,
            "digest": f"sha256:{digest}",
            "browser_download_url": url,
        }],
    }


def gh(*args, timeout=60):
    run = subprocess.run(["gh", *args], capture_output=True, text=True, timeout=timeout, check=True)
    return run.stdout


def stage(repo, tag, signed_apk, output, snapshot_only=False):
    tag_key(tag)
    stable = json.loads(gh("api", f"repos/{repo}/releases/latest"))
    if stable.get("tag_name") != tag:
        print("Skipping delta for a release that is not latest.")
        return
    target = assets_for(stable)
    if target is None or not matching_apk(signed_apk, target):
        raise ValueError("Signed target is not the canonical published stable APK")
    snapshot = release_snapshot(repo, stable, target)
    output.mkdir()
    (output / RELEASE_SNAPSHOT).write_text(
        json.dumps(snapshot, ensure_ascii=False, separators=(",", ":")) + "\n",
        encoding="utf-8",
    )
    if snapshot_only:
        return
    # A transient history lookup failure should only cost us the patches.
    # The verified target above is independent of the candidate bases.
    try:
        releases = json.loads(gh("api", f"repos/{repo}/releases?per_page=30"))
        if not isinstance(releases, list):
            raise ValueError("Not a list of releases")
    except (OSError, ValueError, subprocess.SubprocessError) as error:
        print(f"Skipping delta bases: {error.__class__.__name__}", file=sys.stderr)
        return
    patches = []
    for base_tag, base_asset in previous(releases, tag):
        if any(p["from"] == base_asset[2] for p in patches):
            continue
        try:
            with tempfile.TemporaryDirectory(prefix="pocket-delta-base-") as tmp:
                gh("release", "download", base_tag, "--repo", repo,
                   "--pattern", base_asset[0], "--dir", tmp, timeout=180)
                patch = build_patch(Path(tmp) / base_asset[0], base_asset,
                                    signed_apk, target[2], output)
                if patch is not None:
                    patches.append(patch)
                else:
                    print(f"Skipped {base_tag}: delta savings below threshold or identical APK")
        except (OSError, ValueError, subprocess.SubprocessError, apk_delta.DeltaError) as error:
            print(f"Skipped {base_tag}: {error.__class__.__name__}", file=sys.stderr)
    if not patches:
        print("No useful deltas; stable APK remains available.")
        return
    (output / MANIFEST).write_text(
        json.dumps(manifest(tag, target[2], patches), separators=(",", ":")) + "\n",
        encoding="utf-8",
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True, choices=["KouzakiUmi/dsh-pocket"])
    parser.add_argument("--tag", required=True)
    parser.add_argument("--apk", type=Path, required=True)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--snapshot-only", action="store_true")
    args = parser.parse_args()
    stage(args.repo, args.tag, args.apk, args.out, snapshot_only=args.snapshot_only)


if __name__ == "__main__":
    main()
