#!/usr/bin/env python3
"""Extract the pinned Android runtime or sign a separately built DSH Pocket APK."""
import argparse
import base64
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
from urllib.parse import quote
import zipfile

ROOT = Path(__file__).resolve().parents[1]
PIN = ROOT / 'tooling/pocket-bootstrap.json'
REPO = 'KouzakiUmi/dsh-pocket'
PACKAGE = 'io.github.kouzakiumi.dsh_pocket'
CERT = 'a53379ce8ac3d3ac7a1a5aa7250de0637f89230bfa27f4631071685a54296c5b'
ABI = 'arm64-v8a'
JNI = {'libandroid-shmem.so', 'libproot-loader.so', 'libproot.so', 'libtalloc.so'}
MANIFEST = 'assets/runtime/manifest.json'
# Signing runs from a sparse checkout with this script alone.
CORE_LOCK = 'ceb2d249a15dd86e2d6a2b3d1017348470f47d93cc53ddca6800ce7afe72fbb1'
DONOR_ENGINE = '01e8482018873d27114807927b6587891611691c916e2f58373220097833102f'
AGENT_HOST = 'assets/agent-host/'
AGENT_FILES = ('package.json', 'bin/dsh-go-agents.js', 'lib/server.js', 'lib/agents/hub.js',
               'lib/agents/routes.js', 'lib/agents/commands.js',
               'lib/agents/rooms.js', 'lib/agents/peers-mcp.js', 'lib/agents/gateway.js', 'lib/agents/gateway-translate.js', 'lib/agents/identity.js',
               'lib/agents/pi-process.js', 'lib/agents/pi-dialogs.js', 'lib/agents/pi-history.js', 'lib/agents/pi-transcript.js', 'lib/agents/pi-rpc.js',
               'lib/hive/feed.js', 'lib/hive/node.js', 'lib/hive/room.js', 'lib/gateway/gateway.js', 'lib/gateway/noise.js',
               'lib/service/install.js', 'lib/vendor/agent-backends/manifest.json',
               'lib/vendor/agent-backends/agent-backends.mjs')


def digest(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def require_native_archive(apk):
    names = apk.namelist()
    if len(set(names)) != len(names):
        raise ValueError('Duplicate APK paths')
    forbidden = {'libflutter.so', 'libapp.so', 'libdart.so', 'kernel_blob.bin', 'vm_snapshot_data',
                 'isolate_snapshot_data'}
    for name in names:
        if 'flutter_assets' in name.split('/') or Path(name).name in forbidden:
            raise ValueError('Embedded Dart or Flutter asset: ' + name)


def runtime(apk, *, donor=False):
    manifest = json.loads(apk.read(MANIFEST))
    revision, version = ('r26', '0.3.0-rc.2') if donor else ('r31', '0.4.0-rc.2')
    if (manifest['abi'] != ABI or set(manifest['jniLibs']) != JNI
            or manifest.get('dshVersion') != version
            or not manifest['runtimeVersion'].startswith(f'{revision}-dsh{version}-node26.15.0-')):
        raise ValueError('Unexpected runtime or JNI library set')
    if not donor:
        if manifest.get('build', {}).get('dshLockSha256') != CORE_LOCK:
            raise ValueError('Unexpected Core lock')
        engine = manifest['layers']['engine']
        asset = f'engine-{ABI}.tar.xz'
        if engine['asset'] != asset or engine['sha256'] == DONOR_ENGINE:
            raise ValueError('Unexpected engine layer')
        with apk.open('assets/runtime/' + asset) as stream:
            if hashlib.file_digest(stream, 'sha256').hexdigest() != engine['sha256']:
                raise ValueError('Engine layer checksum mismatch')
    return manifest


def extract(apk, output, expected):
    if digest(apk) != expected:
        raise ValueError('Bootstrap APK SHA-256 mismatch')
    with zipfile.ZipFile(apk) as z:
        manifest = runtime(z, donor=True)
        if output.exists():
            if not (output / MANIFEST).is_file() or (output / MANIFEST).read_bytes() != z.read(MANIFEST):
                raise ValueError(f'Preserving existing runtime in {output}. Use a clean build directory.')
            return
        output.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.TemporaryDirectory(dir=output.parent) as tmp:
            tree = Path(tmp) / ABI
            for entry in z.infolist():
                path = entry.filename
                if path.startswith('assets/runtime/') and not entry.is_dir():
                    if '\\' in path or '..' in path.split('/'):
                        raise ValueError('Invalid runtime asset path')
                    target = tree / path
                elif path.startswith(f'lib/{ABI}/') and path.split('/', 2)[2] in manifest['jniLibs']:
                    target = tree / 'jniLibs' / ABI / Path(path).name
                else:
                    continue
                target.parent.mkdir(parents=True, exist_ok=True)
                with z.open(entry) as source, target.open('xb') as dest:
                    shutil.copyfileobj(source, dest)
            tree.rename(output)


def bootstrap(apk, output):
    pin = json.loads(PIN.read_bytes())
    version = re.fullmatch(r'v(\d+\.\d+\.\d+)\+\d+', pin['tag'])
    if not version or not re.fullmatch(r'[0-9a-f]{64}', pin['sha256']):
        raise ValueError('Invalid bootstrap pin')
    with tempfile.TemporaryDirectory() as folder:
        if apk is None:
            filename = f'dsh-pocket-{version[1]}-arm64.apk'
            apk = Path(folder) / filename
            url = f"https://github.com/{REPO}/releases/download/{quote(pin['tag'])}/{filename}"
            subprocess.run(['curl', '--fail', '--location', '--proto', '=https', '--retry', '2',
                            '--output', apk, url], check=True)
        extract(apk, output, pin['sha256'])


def verify_apk(path, tools, version, number, signed=True):
    def tool(name):
        suffix = ('.bat' if name == 'apksigner' else '.exe') if os.name == 'nt' else ''
        return tools / (name + suffix)

    with zipfile.ZipFile(path) as z:
        runtime(z)
        require_native_archive(z)
        for asset in ('assets/dsh-pocket-plugins.zip', 'assets/guardian/dsh-pocket-guardian.zip',
                      *(AGENT_HOST + name for name in AGENT_FILES)):
            if z.getinfo(asset).file_size <= 0:
                raise ValueError('Empty Android asset: ' + asset)
        vendor = AGENT_HOST + 'lib/vendor/agent-backends/'
        entry = json.loads(z.read(vendor + 'manifest.json'))['files']['agent-backends.mjs']
        backend = z.read(vendor + 'agent-backends.mjs')
        if len(backend) != entry['bytes'] or hashlib.sha256(backend).hexdigest() != entry['sha256']:
            raise ValueError('Agent backend checksum mismatch')
    text = subprocess.check_output([tool('aapt2'), 'dump', 'badging', path], encoding='utf-8', errors='replace')
    identity = f"package: name='{PACKAGE}' versionCode='{number}' versionName='{version}'"
    if not text.startswith(identity) or f"native-code: '{ABI}'" not in map(str.strip, text.splitlines()):
        raise ValueError('Unexpected Android package, version or ABI')
    if signed:
        certs = subprocess.check_output([tool('apksigner'), 'verify', '--print-certs', path], encoding='utf-8')
        if re.findall(r'^Signer #\d+ certificate SHA-256 digest: ([0-9a-f]+)', certs, re.M) != [CERT]:
            raise ValueError('Unexpected DSH Pocket signing certificate')


def sign(source, output, tools, version, number):
    # The build and publish jobs never receive either secret. No project build
    # tools or APK code run in this step. Pass the password via the environment.
    encoded = os.environ.pop('POCKET_SIGNING_KEY')
    password = os.environ.pop('POCKET_SIGNING_PASSWORD')
    verify_apk(source, tools, version, number, signed=False)
    output.mkdir(parents=True, exist_ok=True)
    target = output / f'dsh-pocket-{version}-arm64.apk'
    with tempfile.TemporaryDirectory() as temp:
        key = Path(temp) / 'pocket.p12'
        key.write_bytes(base64.b64decode(''.join(encoded.split()), validate=True))
        subprocess.run([tools / 'apksigner', 'sign', '--ks', key, '--ks-type', 'PKCS12',
                        '--ks-key-alias', 'pocket', '--ks-pass', 'env:STORE_PASS', '--key-pass', 'env:STORE_PASS',
                        '--v1-signing-enabled', 'true', '--v2-signing-enabled', 'true',
                        '--v3-signing-enabled', 'true', '--v4-signing-enabled', 'false',
                        '--out', target, source], check=True, env={**os.environ, 'STORE_PASS': password})
    verify_apk(target, tools, version, number)
    print(f'{target.name} v{version}+{number} sha256={digest(target)}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest='action', required=True)
    init = actions.add_parser('bootstrap')
    init.add_argument('--apk', type=Path, help='Use a local copy of the pinned APK')
    init.add_argument('--out', type=Path, default=ROOT / 'runtime/out' / ABI)
    signer = actions.add_parser('sign')
    signer.add_argument('apk', type=Path)
    signer.add_argument('--tools', type=Path, required=True)
    signer.add_argument('--out', type=Path, required=True)
    signer.add_argument('--version', required=True)
    signer.add_argument('--number', type=int, required=True)
    args = parser.parse_args()
    if args.action == 'bootstrap':
        bootstrap(args.apk, args.out)
    else:
        if not re.fullmatch(r'\d+\.\d+\.\d+', args.version) or args.number <= 0:
            parser.error('Expected a numeric Android version and positive build number')
        sign(args.apk, args.out, args.tools, args.version, args.number)


if __name__ == '__main__':
    main()
