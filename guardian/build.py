#!/usr/bin/env python3
"""Build the optional arm64 KernelSU guardian with the Android NDK and Python 3."""
import argparse
import hashlib
import io
import os
from pathlib import Path
import stat
import subprocess
import sys
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parent
MODULE = ROOT / 'module'
FILES = {
    'module.prop': 0o644,
    'customize.sh': 0o755,
    'service.sh': 0o755,
    'action.sh': 0o755,
    'cleanup.sh': 0o644,
    'guest-tmp.sh': 0o755,
    'guest-tmp.py': 0o644,
}
DIGEST_SLOT = b'@GUARDIAN_SHA256@'


def compile_guardian(ndk):
    host = {'win32': 'windows-x86_64', 'linux': 'linux-x86_64'}.get(sys.platform)
    if not host:
        raise SystemExit('Use a Windows or Linux x86_64 NDK host')
    clang = ndk / 'toolchains' / 'llvm' / 'prebuilt' / host / 'bin' / ('clang.exe' if os.name == 'nt' else 'clang')
    if not clang.is_file():
        raise SystemExit(f'NDK Clang not found: {clang}')
    with tempfile.TemporaryDirectory(prefix='guardian-', dir=ROOT) as tmp:
        target = Path(tmp) / 'root-session'
        subprocess.run([
            str(clang), '--target=aarch64-linux-android26', '-std=c11', '-O2',
            '-Wall', '-Wextra', '-Werror', '-fPIE', '-pie', '-fstack-protector-strong',
            '-Wl,-z,relro,-z,now', '-Wl,--strip-all', 'root-session.c', '-o', str(target),
        ], cwd=ROOT / 'native', check=True, env={**os.environ, 'TMPDIR': tmp, 'TEMP': tmp, 'TMP': tmp})
        return target.read_bytes()


def package(binary):
    digest = hashlib.sha256(binary).hexdigest().encode('ascii')
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, 'w') as archive:
        for name, mode in {**FILES, 'root-session': 0o700}.items():
            if name == 'root-session':
                content = binary
            else:
                content = (MODULE / name).read_text(encoding='utf-8').encode('utf-8')
            if name == 'customize.sh':
                if content.count(DIGEST_SLOT) != 1:
                    raise SystemExit('Missing or duplicate guardian digest placeholder')
                content = content.replace(DIGEST_SLOT, digest)
            entry = zipfile.ZipInfo(name, (2026, 12, 14, 0, 0, 0))
            entry.create_system = 3
            entry.external_attr = (stat.S_IFREG | mode) << 16
            archive.writestr(entry, content, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    with zipfile.ZipFile(buffer) as archive:
        actual = hashlib.sha256(archive.read('root-session')).hexdigest()
        if archive.testzip() or f'EXPECT="{actual}"'.encode('ascii') not in archive.read('customize.sh'):
            raise SystemExit('Guardian ZIP verification failed')
    return buffer.getvalue()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ndk', type=Path, default=os.getenv('ANDROID_NDK_ROOT') or os.getenv('ANDROID_NDK_HOME'))
    parser.add_argument('--output', type=Path,
                        default=os.getenv('GUARDIAN_ZIP') or ROOT / 'out/DSH-Pocket-Guardian-arm64-ksu.zip')
    parser.add_argument('--check', action='store_true', help='Compile and verify the ZIP in memory without saving it')
    args = parser.parse_args()
    if not args.ndk:
        parser.error('Pass --ndk or set ANDROID_NDK_ROOT')
    binary = compile_guardian(args.ndk.resolve())
    data = package(binary)
    print('root-session sha256:', hashlib.sha256(binary).hexdigest())
    print('guardian ZIP sha256:', hashlib.sha256(data).hexdigest())
    if not args.check:
        args.output.parent.mkdir(parents=True, exist_ok=True)
        args.output.write_bytes(data)
        print(args.output)


if __name__ == '__main__':
    main()
