"""Build the arm64 Root release with pinned Node 26. Pocket CI uses --r26.

Supply the verified r26 bootstrap directory, or the older r20 runtime/out/arm64-v8a
directory and the official Go 1.9.0 arm64 APK (PRoot and licenses only).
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
VERSION = "0.4.0-rc.2"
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
                    "--registry=https://registry.npmjs.org", "--cache", str(cache),
                    "--include=optional" if optional else "--omit=optional"],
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
    final[rt.DSH_DELETION_MODULE] = inputs["deletionModuleSha256"]
    for path, expected in final.items():
        data = (installed / path).read_bytes()
        check(digest(data) == expected, "patched file checksum: " + path)
        if not rt.dsh_drop_reason(path, ABI, True):
            previous = entries.get(DSH + path)
            entries[DSH + path] = rt.Entry("file", previous.mode if previous else 0o644, data=data, origin="dsh")


def check_session_payload(archive):
    """Check the actual layer, not just the staging area or a working web listener."""
    expected = {DSH + rt.DSH_DELETION_MODULE: file_digest(RUNTIME / "session-deletion/core.mjs")}
    expected['opt/dsh-go/direct/proot-pid.mjs'] = file_digest(RUNTIME / 'direct/proot-pid.mjs')
    source = RUNTIME / 'bridge/dsh-go-bridge'
    for name in ('lib/agents/dsh-peer.js', 'lib/agents/peers.js', 'lib/agents/request-admission.js', 'lib/index.js', 'lib/agents/hub.js', 'lib/agents/remote.js', 'lib/agents/agent-install.js',
                 'lib/terminals/engine.js',
                 'lib/hive/node.js', 'lib/hive/feed.js', 'lib/hive/room.js', 'lib/agents/rooms.js',
                 'lib/agents/peers-mcp.js', 'lib/agents/gateway.js', 'lib/agents/gateway-translate.js', 'lib/agents/identity.js',
                 'lib/agents/pi-process.js', 'lib/agents/pi-dialogs.js', 'lib/agents/pi-history.js', 'lib/agents/pi-transcript.js', 'lib/agents/pi-rpc.js',
                 'lib/vendor/agent-backends/manifest.json', 'lib/vendor/agent-backends/agent-backends.mjs'):
        expected[BRIDGE + name] = file_digest(source / name)
    required = {DSH + 'node_modules/@deepseek-ai/dsh-api-terminal-controller/lib/types/' + name + '.js'
                for name in ('terminal', 'agent', 'retention', 'shells', 'stream', 'screen')}
    with tarfile.open(archive, mode="r|xz") as tar:
        for item in tar:
            if item.name in expected:
                check(item.isfile() and digest(tar.extractfile(item).read()) == expected.pop(item.name),
                      "invalid engine component: " + item.name)
            if item.name in required and item.isfile() and item.size:
                required.remove(item.name)
    check(not expected and not required, 'missing engine components: ' + str(sorted(required | expected.keys())))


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
        if not rel:
            continue
        if not (installed / rel / "package.json").is_file():
            # npm may ignore a failed optional download. An explicitly targeted
            # Linux ARM64 package is required for this offline distribution.
            required = (record.get("os") == ["linux"] and record.get("cpu") == ["arm64"]
                        and "glibc" in record.get("libc", ["glibc"]))
            check(not required, "missing Linux ARM64 package: " + rel)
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
                    if shim.is_symlink():
                        if shim.resolve() != (installed / path.removeprefix(DSH)).resolve():
                            continue
                        bins[link] = path
                        continue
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
    stage = work / "bridge"
    shutil.copytree(source / "lib", stage / "lib")
    for name in ("package.json", "package-lock.json", "cordis.patch.yml", "PRESET-NOTICE.txt"):
        shutil.copyfile(source / name, stage / name)
    return {BRIDGE + p.relative_to(stage).as_posix(): rt.Entry("file", 0o644, path=p, origin="bridge")
            for p in stage.rglob("*") if p.is_file()}


def read_layer(assets, layer, *, engine, keep_support=False, counts=None):
    path = assets / layer["asset"]
    check(file_digest(path) == layer["sha256"], "runtime layer checksum mismatch")
    entries = {}
    with tarfile.open(path, mode="r|xz") as tar:
        for member in tar:
            name = member.name
            if counts is not None:
                counts["dir" if member.isdir() else "symlink" if member.issym() else "file"] += 1
            if engine and (name == "opt/dsh" or name.startswith(DSH)):
                continue
            if engine and not keep_support and (name == "opt/dsh-go" or name.startswith("opt/dsh-go/")):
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


def build(old, destination, cache, apk=None):
    assets = old / "assets/runtime"
    manifest = json.loads((assets / "manifest.json").read_bytes())
    pocket = apk is None
    if pocket:
        check(manifest["abi"] == ABI and manifest["schema"] == 2 and
              manifest["runtimeVersion"].startswith("r26-dsh0.3.0-rc.2-node26.15.0-") and
              manifest["upgrade"]["paths"] == rt.ENGINE_PATHS, "expected the verified Pocket r26 bootstrap")
    else:
        check(file_digest(assets / "manifest.json") == R20, "expected the personal r20 manifest")
    if destination.exists():
        check(pocket and destination.is_dir() and not destination.is_symlink(),
              "output already exists: " + str(destination))
    destination.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=destination.parent) as directory:
        work = Path(directory)
        stage = work / ABI
        output = stage / "assets/runtime"
        output.mkdir(parents=True)
        names = json.loads((PATCHES / "pins.json").read_bytes())["targetSets"]["android"]
        print("Assembling the locked Core...", flush=True)
        added = engine_packages(work, cache, names)
        previous = dict.fromkeys(("dir", "file", "symlink"), 0)
        if pocket:
            # The signed donor is SHA-pinned by pocket_release.bootstrap. Keep its
            # Ubuntu layer, JNI, pnpm, gh and notices byte-for-byte. Rebuild the bridge below.
            base_layer = manifest["layers"]["base"]
            base_file = assets / base_layer["asset"]
            check(file_digest(base_file) == base_layer["sha256"], "base layer checksum mismatch")
            shutil.copyfile(base_file, output / base_file.name)
            shutil.copytree(assets / "licenses", output / "licenses")
            shutil.copytree(old / "jniLibs", stage / "jniLibs")
        else:
            base = read_layer(assets, manifest["layers"]["base"], engine=False)
            module("pocket_dev").prepare(rt, base, manifest, output)
        entries = read_layer(assets, manifest["layers"]["engine"], engine=True,
                             keep_support=pocket, counts=previous)
        info = json.loads(entries[INFO].read())
        lock_hash = file_digest(RUNTIME / "locks" / ("dsh-" + VERSION) / "package-lock.json")
        node_version = manifest["nodeVersion"]
        check(node_version == "26.15.0" and "opt/node/bin/node" in entries, "missing Node 26")
        if pocket:
            check(info["upgrade"] == manifest["upgrade"] and "opt/node/bin/gh" in entries and
                  BRIDGE + "lib/index.js" in entries, "unexpected bootstrap support files")
        else:
            check(manifest["upgrade"]["paths"] == [p for p in rt.ENGINE_PATHS if p != "usr/local/bin/gh"], "engine upgrade scope changed")
            manifest["upgrade"]["paths"] = rt.ENGINE_PATHS
            install_proot(apk, stage, manifest)
        info["prootVersion"] = manifest["prootVersion"]
        # Do not overlay stale donor code or depend on what the donor happened to ship.
        entries = {name: entry for name, entry in entries.items() if not name.startswith(BRIDGE)}
        added.update(bridge_files(work, cache))
        # Rebuild both launch and registry metadata. r20 injected a registry
        # into PRoot's env -i, bypassing the user's pnpm configuration.
        manifest.update(launch=rt.launch_template(), **rt.registry_defaults())
        info.update(dshVersion=VERSION, nodeVersion=node_version, dshPatches=names,
                    upgrade=manifest["upgrade"], **rt.registry_defaults())
        # Rebuild installed host support files from the merged Go source, including the direct preload.
        overlay = rt.overlay_entries(info, with_pnpm=True, with_bridge=True)
        entries.update({p: e for p, e in overlay.items() if any(p == root or p.startswith(root + "/") for root in rt.ENGINE_PATHS)})
        entries.update(added)
        if not pocket:
            github_cli(entries)
        entries["opt/dsh-go/direct/native-addons.json"] = rt.Entry("file", 0o644, data=encoded(rt.direct_native_inventory(entries)))
        check("opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js" in entries, "missing CLI")
        check(json.loads(entries[DSH + "node_modules/@deepseek-ai/dsh/package.json"].read())["version"] == VERSION,
              "packaged DSH does not match requested version")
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
        version = f"r31-dsh{VERSION}-node{node_version}-ubuntu24.04.5-{suffix}"
        info["runtimeVersion"] = version
        entries[INFO] = rt.Entry("file", 0o644, data=encoded(info))
        args = SimpleNamespace(compress="xz", threads=4, xz_preset=3, epoch=manifest["build"]["sourceDateEpoch"])
        print("Writing " + version, flush=True)
        archive = output / manifest["layers"]["engine"]["asset"]
        engine = rt.write_archive(entries, str(archive), args, layered=True)
        check_session_payload(archive)
        manifest["layers"]["engine"] = rt.layer_descriptor(engine)
        manifest.update(dshVersion=VERSION, nodeVersion=node_version, runtimeVersion=version, dshPatches=names)
        if pocket:
            manifest["entries"] = {kind: manifest["entries"][kind] - previous[kind] + engine["counts"][kind]
                                   for kind in previous}
        else:
            manifest["entries"] = {kind: sum(e.kind == kind for e in (base | entries).values()) for kind in previous}
        for key, field in (("rootfsBytes", "bytes"), ("tarBytes", "tarBytes"), ("uncompressedBytes", "uncompressedBytes")):
            manifest[key] = sum(item[field] for item in manifest["layers"].values())
        manifest["build"].update(inputsSha256_12=suffix, dshLockSha256=lock_hash)
        if not pocket:
            manifest["build"]["prootApkSha256"] = UPSTREAM
        (output / "manifest.json").write_bytes(encoded(manifest))
        if destination.exists():
            # A second local build may reuse exactly the same verified output.
            # Never replace an unrelated tree or treat stale bytes as current.
            def snapshot(root):
                files = {}
                for item in root.rglob("*"):
                    check(not item.is_symlink(), "unexpected runtime output link: " + str(item))
                    if item.is_file():
                        files[item.relative_to(root)] = file_digest(item)
                return files
            check(snapshot(stage) == snapshot(destination),
                  "different existing runtime; use a clean output directory: " + str(destination))
            print(version + " (already built)", flush=True)
            return
        stage.rename(destination)
        print(version, flush=True)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    donor = parser.add_mutually_exclusive_group(required=True)
    donor.add_argument("--r20", type=Path)
    donor.add_argument("--r26", type=Path, help="extracted, verified Pocket bootstrap directory")
    parser.add_argument("--out", required=True, type=Path)
    parser.add_argument("--npm-cache", required=True, type=Path)
    parser.add_argument("--upstream-apk", type=Path)
    options = parser.parse_args()
    if bool(options.r20) != bool(options.upstream_apk):
        parser.error("--upstream-apk is required only with --r20")
    build((options.r20 or options.r26).resolve(), options.out.resolve(), options.npm_cache.resolve(),
          options.upstream_apk.resolve() if options.upstream_apk else None)
