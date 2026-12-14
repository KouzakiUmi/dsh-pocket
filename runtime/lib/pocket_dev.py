"""Include a locked Ubuntu arm64 development environment in Pocket's base layer.

Regenerate the lock with rtbuild.resolve-debs and the base's dpkg/status. Use
Ubuntu archive signatures and SHA256 for each noble, noble-updates and
noble-security main/binary-arm64/Packages.xz, as in build-runtime.sh.
Keep libgcc-s1 and libstdc++6 in sync with gcc-14-base.
"""
import concurrent.futures
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile
from types import SimpleNamespace

RUNTIME = Path(__file__).resolve().parents[1]
LOCK = RUNTIME / "locks/pocket-dev-noble-arm64.json"
CACHE = RUNTIME / ".cache/pocket-dev"
SOURCES = ("https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports/",
           "https://ports.ubuntu.com/ubuntu-ports/",
           "https://launchpad.net/ubuntu/+archive/primary/+files/")
COMMANDS = "curl wget ssh scp ssh-keygen make gcc g++ cc c++ ld pkg-config patch zip unzip jq".split()


def fetch(record):
    name = Path(record["filename"]).name
    target = CACHE / "debs" / name

    def valid(path):
        return (path.is_file() and path.stat().st_size == record["size"]
                and hashlib.sha256(path.read_bytes()).hexdigest() == record["sha256"])

    if valid(target):
        return str(target)
    with tempfile.TemporaryDirectory(dir=target.parent) as tmp:
        partial = Path(tmp) / name
        for host in SOURCES:
            url = host + (name if host == SOURCES[-1] else record["filename"])
            result = subprocess.run(["curl", "--proto", "=https", "--connect-timeout", "10",
                                     "--max-time", "120", "-fsSL", url, "-o", str(partial)])
            if result.returncode == 0 and valid(partial):
                partial.replace(target)
                return str(target)
    raise ValueError("Failed to download the pinned Ubuntu package " + name)


def alternatives(rt, base):
    # Apply the compiler aliases normally registered by the arm64 postinst scripts.
    for name, program in (("cc", "gcc"), ("c++", "g++"), ("c89", "c89-gcc"),
                          ("c99", "c99-gcc"), ("cpp", "cpp")):
        binary = "/usr/bin/" + program
        alias = "/lib/cpp" if name == "cpp" else "/usr/bin/" + name
        priority = 10 if name == "cpp" else 20
        base["usr/lib/cpp" if name == "cpp" else alias[1:]] = rt.Entry(
            "symlink", 0o777, link="/etc/alternatives/" + name, origin="deb")
        base["etc/alternatives/" + name] = rt.Entry("symlink", 0o777, link=binary, origin="deb")
        base["var/lib/dpkg/alternatives/" + name] = rt.Entry(
            "file", 0o644, data=f"auto\n{alias}\n\n{binary}\n{priority}\n\n".encode(), origin="deb")


def prepare(rt, base, manifest, output):
    lock = json.loads(LOCK.read_bytes())
    layer = manifest["layers"]["base"]
    if manifest["abi"] != "arm64-v8a" or layer["sha256"] != lock["baseSha256"]:
        raise ValueError("Pocket development tools require the verified r20 arm64 base")
    (CACHE / "debs").mkdir(parents=True, exist_ok=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=8) as executor:
        debs = list(executor.map(fetch, lock["packages"]))
    report = {"convertedHardlinks": [], "relativizedSymlinks": 0}
    rt.install_debs(base, debs, report, lambda *_: None)
    alternatives(rt, base)
    rt.normalize_entries(base, report)
    for path in ["usr/bin/" + cmd for cmd in COMMANDS] + ["usr/include/stdio.h", "usr/include/c++/13/vector"]:
        if rt.archive_file(base, path) is None:
            raise ValueError("Missing development tool or header " + path)
    if rt.base_compatibility(base, with_python=True) != manifest["baseCompatibility"]:
        raise ValueError("Unexpected Ubuntu or Python change")
    sources = {"base": layer["sha256"], "debs": sorted(pkg["sha256"] for pkg in lock["packages"])}
    args = SimpleNamespace(abi=manifest["abi"], base_cache=str(CACHE / "layers"),
                           compress="xz", threads=4, xz_preset=3, epoch=manifest["build"]["sourceDateEpoch"])
    stats, cached = rt.write_base_archive(base, str(output / layer["asset"]), args, sources)
    manifest["layers"]["base"] = rt.layer_descriptor(stats)
    # A changed base requires a new identity. Compressor versions must not alter it.
    manifest["upgrade"]["baseId"] = stats["tarSha256"]
    manifest["build"]["pocketDevLockSha256"] = hashlib.sha256(LOCK.read_bytes()).hexdigest()
    print(f"Pocket base {cached['status']}, {len(debs)} pinned packages, {stats['archiveBytes']} bytes",
          flush=True)
