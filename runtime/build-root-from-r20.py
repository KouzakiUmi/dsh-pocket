"""Build the arm64 Root release on a Windows PC using the verified r20 Ubuntu layer and its pinned Node 26 engine.

Supply the r20 runtime/out/arm64-v8a directory and the official Go 1.9.0 arm64 APK (PRoot and licenses only).
npm resolves the target platform. Package modes, symlinks and file contents come from the
locked registry archives, not from the Windows checkout. Lifecycle scripts stay disabled.
"""
import argparse
import base64
import hashlib
import importlib.util
import io
import json
import os
from pathlib import Path, PurePosixPath
import posixpath
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile
from types import SimpleNamespace

RUNTIME = Path(__file__).resolve().parent
ABI = "arm64-v8a"
VERSION = "0.3.0-rc.2"
PROOT_DONOR_CORE = "0.3.0-rc.1"  # PRoot and licenses come from the verified Go 1.9.0 APK.
R20 = "3648eba48a36c3bef6fb516d5ffec8fd7bf453f55a007e953df38682cd78f491"
PATCHES = RUNTIME / "patches"
DSH = "opt/dsh/"
BRIDGE = "opt/dsh-go/dsh-go-bridge/"
INFO = "etc/dsh-app/runtime.json"


def digest(data):
    return hashlib.sha256(data).hexdigest()


def file_digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def encoded(value):
    return (json.dumps(value, ensure_ascii=False, indent=2, sort_keys=True) + "\n").encode()


def check(value, message):
    if not value:
        raise ValueError(message)


def module(name):
    spec = importlib.util.spec_from_file_location(name, RUNTIME / "lib" / (name + ".py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


rt = module("rtbuild")


def prefix(lock, path, cache, optional=True):
    path.mkdir(parents=True, exist_ok=True)
    for name in ("package.json", "package-lock.json"):
        shutil.copyfile(lock / name, path / name)
    subprocess.run([shutil.which("npm.cmd") or "npm", "ci", "--cpu=arm64", "--os=linux", "--libc=glibc",
                    "--ignore-scripts", "--no-audit", "--no-fund", "--prefer-offline",
                    "--cache", str(cache), "--include=optional" if optional else "--omit=optional"],
                   cwd=path, check=True)


def add_package(entries, rel, record, cache):
    algorithm, checksum = record["integrity"].split("-", 1)
    raw_hash = base64.b64decode(checksum, validate=True).hex()
    archive = cache / "_cacache/content-v2" / algorithm / raw_hash[:2] / raw_hash[2:4] / raw_hash[4:]
    with archive.open("rb") as stream:
        check(hashlib.file_digest(stream, algorithm).hexdigest() == raw_hash, "npm archive checksum: " + rel)
        stream.seek(0)
        with tarfile.open(fileobj=stream, mode="r|gz") as tar:
            for member in tar:
                parts = PurePosixPath(member.name).parts
                if len(parts) < 2 or member.isdir():
                    continue
                check(not member.name.startswith("/") and ".." not in parts and "\\" not in member.name,
                      "invalid npm archive path in " + rel)
                name = rel + "/" + "/".join(parts[1:])
                path = DSH + name
                if rt.dsh_drop_reason(name, ABI, True):
                    continue
                if member.issym():
                    entries[path] = rt.Entry("symlink", 0o777, link=member.linkname, origin="dsh")
                    continue
                check(member.isfile(), "unsupported npm archive entry: " + path)
                data = tar.extractfile(member).read()
                mode = 0o755 if member.mode & 0o111 else 0o644
                if data.startswith(b"\x7fELF"):
                    info = rt.elf_summary(data)
                    if info["e_machine"] != 183 or info["musl"]:
                        continue
                    if path.endswith("/spawn-helper"):
                        mode = 0o755
                    if path in rt.DEBUG_BLANKED:
                        data = rt.blank_debug_sections(data)
                entries[path] = rt.Entry("file", mode, data=data, origin="dsh")


def add_patched_files(entries, installed, inputs):
    # npm tarballs lack files created by patch-dsh outside the .diff chain.
    final = {}
    for patch in inputs["patches"]:
        final.update({path: pin["after"] for path, pin in patch["pins"].items()})
    final[rt.DSH_DELETION_MODULE] = inputs["companionSha256"]
    for path, expected in final.items():
        data = (installed / path).read_bytes()
        check(digest(data) == expected, "patched file checksum: " + path)
        if not rt.dsh_drop_reason(path, ABI, True):
            previous = entries.get(DSH + path)
            entries[DSH + path] = rt.Entry("file", previous.mode if previous else 0o644, data=data, origin="dsh")


def check_session_payload(archive):
    """A healthy web listener does not imply that session persistence loaded."""
    path = DSH + rt.DSH_DELETION_MODULE
    expected = file_digest(RUNTIME / "session-deletion/core.mjs")
    with tarfile.open(archive, mode="r|xz") as tar:
        for item in tar:
            if item.name == path:
                check(item.isfile() and digest(tar.extractfile(item).read()) == expected,
                      "invalid session module: " + path)
                return
    raise ValueError("missing session module: " + path)


def github_cli(entries):
    """Use the official arm64 gh tarball. Only the executable and its license enter the engine."""
    import urllib.request
    name = "gh_2.107.0_linux_arm64"
    path = RUNTIME / ".cache" / (name + ".tar.gz")
    path.parent.mkdir(parents=True, exist_ok=True)
    expected = "2aa49071b5cc4665ae6f3af7d513f874fa9a648daf0aa4107f0630444ffbca1f"
    if not path.is_file():
        with urllib.request.urlopen("https://github.com/cli/cli/releases/download/v2.107.0/gh_2.107.0_linux_arm64.tar.gz", timeout=90) as response:
            package = response.read()
        check(digest(package) == expected, "gh download checksum mismatch")
        path.write_bytes(package)
    check(file_digest(path) == expected, "gh archive checksum mismatch")
    with tarfile.open(path, "r:gz") as archive:
        for file, target, mode in [
            ("bin/gh", "opt/node/bin/gh", 0o755),
            ("LICENSE", "opt/dsh-go/licenses/gh-LICENSE", 0o644),
        ]:
            member = archive.getmember(name + "/" + file)
            check(member.isfile(), "unexpected gh archive member")
            entries[target] = rt.Entry("file", mode, data=archive.extractfile(member).read())
    entries["usr/local/bin/gh"] = rt.Entry("symlink", 0o777, link="../../../opt/node/bin/gh")


def engine_packages(work, cache, names):
    lockdir = RUNTIME / "locks" / ("dsh-" + VERSION)
    installed = work / "dsh"
    prefix(lockdir, installed, cache)
    report = work / "core-target.json"
    subprocess.run([sys.executable, "-X", "utf8", "-I", str(RUNTIME / "lib/rtbuild.py"), "patch-dsh",
                    "--prefix", str(installed), "--dsh-version", VERSION, "--target", "android",
                    "--patches", str(PATCHES), "--target-report", str(report)], check=True)
    patch_report = json.loads(report.read_bytes())
    check(patch_report["selected"] == names, "unexpected Core patch set")
    records = json.loads((lockdir / "package-lock.json").read_bytes())["packages"]
    entries = {}
    bins = {}
    for rel, record in sorted(records.items()):
        if not rel or not (installed / rel / "package.json").is_file():
            continue
        if "integrity" not in record:
            check(record.get("inBundle"), "unlocked npm input: " + rel)
            continue
        add_package(entries, rel, record, cache)
        parent = rel.rsplit("node_modules/", 1)[0] + "node_modules/.bin"
        for name, target in record.get("bin", {}).items():
            path = posixpath.normpath(DSH + rel + "/" + target)
            link = DSH + parent + "/" + name
            if path in entries:
                # npm chooses a single executable if two packages declare the same name.
                if link in bins and bins[link] != path:
                    shim = installed / parent / name
                    text = shim.read_text(encoding="utf8")
                    if posixpath.relpath(path, posixpath.dirname(link)) not in text:
                        continue
                bins[link] = path
    for link, target in bins.items():
        entries[target].mode = 0o755
        entries[link] = rt.Entry("symlink", 0o777, link=posixpath.relpath(target, posixpath.dirname(link)), origin="dsh")
    add_patched_files(entries, installed, patch_report["inputs"])
    for path in rt.ANDROID_MANIFESTS:
        package = entries[DSH + path]
        package.data = rt.android_dsh_manifest(json.loads(package.read()))
    for name in ("package.json", "package-lock.json"):
        entries[DSH + name] = rt.Entry("file", 0o644, data=(lockdir / name).read_bytes(), origin="dsh")
    return entries


def bridge_files(work, cache):
    source = RUNTIME / "bridge/dsh-go-bridge"
    dependencies = work / "bridge-deps"
    prefix(source, dependencies, cache, optional=False)
    stage = work / "bridge"
    subprocess.run([sys.executable, "-I", str(RUNTIME / "lib/bridge_dependencies.py"),
                    "--prefix", str(dependencies), "--out", str(stage)], check=True)
    return {BRIDGE + p.relative_to(stage).as_posix(): rt.Entry("file", 0o644, path=p, origin="bridge")
            for p in stage.rglob("*") if p.is_file()}


def read_layer(assets, layer, *, engine):
    path = assets / layer["asset"]
    check(file_digest(path) == layer["sha256"], "r20 layer checksum mismatch")
    entries = {}
    with tarfile.open(path, mode="r|xz") as tar:
        for member in tar:
            name = member.name
            if engine and (name in ("opt/dsh", "opt/dsh-go") or name.startswith((DSH, "opt/dsh-go/"))):
                continue
            if member.isdir():
                entry = rt.Entry("dir", member.mode)
            elif member.issym():
                entry = rt.Entry("symlink", member.mode, link=member.linkname)
            elif member.isfile():
                entry = rt.Entry("file", member.mode, data=tar.extractfile(member).read())
            else:
                raise ValueError(name)
            entries[name] = entry
    return entries


UPSTREAM = "2edf499846cd9cc30e8c6ef0159edb9bc60b7b307f57f9440b15204231aa3151"


def install_proot(apk, stage, manifest):
    check(file_digest(apk) == UPSTREAM, "expected the official Go v1.9.0 arm64 APK")
    target = stage / "jniLibs" / ABI
    target.mkdir(parents=True)
    with zipfile.ZipFile(apk) as release:
        official = json.loads(release.read("assets/runtime/manifest.json"))
        check(official["abi"] == ABI and official["dshVersion"] == PROOT_DONOR_CORE, "unexpected Go release")
        check(set(official["jniLibs"]) == set(manifest["jniLibs"]), "unexpected PRoot dependency set")
        for field in ("jniLibs", "prootVersion", "tallocVersion", "androidShmemVersion", "nativeMinSdk"):
            manifest[field] = official[field]
        for name, meta in manifest["jniLibs"].items():
            data = release.read("lib/" + ABI + "/" + name)
            check(digest(data) == meta["sha256"], "JNI checksum: " + name)
            (target / name).write_bytes(data)
        licenses = stage / "assets/runtime/licenses"
        licenses.mkdir()
        for name in ("libandroid-shmem-copyright.txt", "libtalloc-notice.txt", "proot-COPYING.txt"):
            (licenses / name).write_bytes(release.read("assets/runtime/licenses/" + name))


def build(old, destination, cache, apk):
    assets = old / "assets/runtime"
    check(file_digest(assets / "manifest.json") == R20, "expected the personal r20 manifest")
    manifest = json.loads((assets / "manifest.json").read_bytes())
    check(not destination.exists(), "output already exists: " + str(destination))
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as directory:
        work = Path(directory)
        stage = work / ABI
        output = stage / "assets/runtime"
        output.mkdir(parents=True)
        names = json.loads((PATCHES / "pins.json").read_bytes())["targetSets"]["android"]
        print("Assembling the locked Core and bridge...", flush=True)
        added = engine_packages(work, cache, names)
        added.update(bridge_files(work, cache))
        print("Checking the r20 base and engine...", flush=True)
        base = read_layer(assets, manifest["layers"]["base"], engine=False)
        module("pocket_dev").prepare(rt, base, manifest, output)
        entries = read_layer(assets, manifest["layers"]["engine"], engine=True)
        info = json.loads(entries[INFO].read())
        lock_hash = file_digest(RUNTIME / "locks" / ("dsh-" + VERSION) / "package-lock.json")
        node_version = manifest["nodeVersion"]
        check(node_version == "26.15.0" and "opt/node/bin/node" in entries, "missing Node 26")
        check(manifest["upgrade"]["paths"] == [p for p in rt.ENGINE_PATHS if p != "usr/local/bin/gh"], "engine upgrade scope changed")
        manifest["upgrade"]["paths"] = rt.ENGINE_PATHS
        install_proot(apk, stage, manifest)
        info["prootVersion"] = manifest["prootVersion"]
        # Rebuild both launch and registry metadata. r20 injected a registry
        # into PRoot's env -i, bypassing the user's pnpm configuration.
        manifest.update(launch=rt.launch_template(), **rt.registry_defaults())
        info.update(dshVersion=VERSION, nodeVersion=node_version, dshPatches=names,
                    upgrade=manifest["upgrade"], **rt.registry_defaults())
        # Rebuild installed host support files from the merged Go source, including the direct preload.
        overlay = rt.overlay_entries(info, with_pnpm=True, with_bridge=True)
        entries.update({p: e for p, e in overlay.items() if any(p == root or p.startswith(root + "/") for root in rt.ENGINE_PATHS)})
        entries.update(added)
        github_cli(entries)
        entries["opt/dsh-go/direct/native-addons.json"] = rt.Entry("file", 0o644, data=encoded(rt.direct_native_inventory(entries)))
        check("opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js" in entries, "missing CLI")
        for p in list(entries):
            for parent in PurePosixPath(p).parents:
                key = parent.as_posix()
                if key != ".":
                    entries.setdefault(key, rt.Entry("dir", 0o755))
                    check(entries[key].kind == "dir", "archive path below non-directory: " + p)
            entry = entries[p]
            if entry.kind == "symlink":
                resolved = posixpath.normpath(posixpath.join(posixpath.dirname(p), entry.link))
                check(not resolved.startswith(("../", "/")), "link escapes root: " + p)
        identity = hashlib.sha256()
        for p, e in sorted(entries.items()):
            identity.update(encoded([p, e.kind, e.mode, e.link, digest(e.read()) if e.kind == "file" else None]))
        suffix = identity.hexdigest()[:12]
        version = f"r26-dsh{VERSION}-node{node_version}-ubuntu24.04.5-{suffix}"
        info["runtimeVersion"] = version
        entries[INFO] = rt.Entry("file", 0o644, data=encoded(info))
        args = SimpleNamespace(compress="xz", threads=4, xz_preset=3, epoch=manifest["build"]["sourceDateEpoch"])
        print("Writing " + version, flush=True)
        archive = output / manifest["layers"]["engine"]["asset"]
        engine = rt.write_archive(entries, str(archive), args, layered=True)
        check_session_payload(archive)
        manifest["layers"]["engine"] = rt.layer_descriptor(engine)
        manifest.update(dshVersion=VERSION, nodeVersion=node_version, runtimeVersion=version, dshPatches=names,
                        entries={kind: sum(e.kind == kind for e in (base | entries).values())
                                 for kind in ("dir", "file", "symlink")})
        for key, field in (("rootfsBytes", "bytes"), ("tarBytes", "tarBytes"), ("uncompressedBytes", "uncompressedBytes")):
            manifest[key] = sum(item[field] for item in manifest["layers"].values())
        manifest["build"].update(inputsSha256_12=suffix, dshLockSha256=lock_hash, prootApkSha256=UPSTREAM)
        (output / "manifest.json").write_bytes(encoded(manifest))
        stage.rename(destination)
        print(version, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--r20", required=True, type=Path)
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--npm-cache", required=True, type=Path)
    parser.add_argument("--upstream-apk", required=True, type=Path)
    options = parser.parse_args()
    build(options.r20.resolve(), options.out.resolve(), options.npm_cache.resolve(), options.upstream_apk.resolve())
