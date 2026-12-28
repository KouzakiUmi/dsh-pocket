#!/usr/bin/env python3
"""Build or verify the Android offline web profile. No installed user profile is read."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'tooling/pocket-plugins'
ASSET = ROOT / 'app/android/app/src/main/assets/dsh-pocket-plugins.zip'
BASE_BUNDLES = ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app']
PLUGINS = {'dsh-prompt-zh', 'dsh-subusage', 'dsh-unified-router'}
PACKAGES = PLUGINS | {'playwright-core'}
MARKER = '.pocket-managed.json'
REGISTRY = 'https://registry.npmjs.org/'
NPM = shutil.which('npm.cmd') or 'npm'
NPM_FLAGS = ['--no-audit', '--no-fund', '--ignore-scripts', '--legacy-peer-deps', '--no-bin-links',
             '--registry=' + REGISTRY]


def check(condition, message):
    if not condition:
        raise ValueError(message)


def check_pin(name, pin):
    version = pin['version']
    check(re.fullmatch(r'(?:0|[1-9][0-9]{0,8})(?:\.(?:0|[1-9][0-9]{0,8})){2}', version),
          f'not a stable version of {name}')
    check(pin['resolved'] == f'{REGISTRY}{name}/-/{name}-{version}.tgz' and
          re.fullmatch(r'sha512-[A-Za-z0-9+/]{86}==', pin['integrity']), f'invalid npm pin for {name}')
    check(pin['license'] == ('MIT' if name in PLUGINS else 'Apache-2.0'), f'license changed: {name}')
    check(not pin.get('hasInstallScript') and not pin.get('link'), f'unsupported package: {name}')


def metadata(source=SOURCE):
    manifest = json.loads((source / 'package.json').read_bytes())
    lock = json.loads((source / 'package-lock.json').read_bytes())['packages']
    bundles = manifest['dsh']['profile']['bundles']
    deps = manifest['dependencies']
    check(bundles[:2] == BASE_BUNDLES and sorted(bundles[2:]) == sorted(deps), 'web bundles differ from dependencies')
    check(deps == lock['']['dependencies'], 'outdated plugin package-lock.json')
    check(set(deps) == PLUGINS and set(lock) == {''} | {'node_modules/' + n for n in PACKAGES},
          'unexpected plugin dependency tree')
    for path, pin in lock.items():
        if not path:
            continue
        name = path.removeprefix('node_modules/')
        check_pin(name, pin)
        if name in deps:
            check(pin['version'] == deps[name], 'plugin version drift')
        expected = {'playwright-core': lock['node_modules/playwright-core']['version']} if name == 'dsh-subusage' else {}
        check(pin.get('dependencies', {}) == expected, f'unreviewed dependencies: {name}')
    return manifest, lock


def managed_record(lock, files, read):
    packages = {}
    for name in sorted(PACKAGES):
        prefix = 'node_modules/' + name + '/'
        digest = hashlib.sha256()
        for path in sorted(p for p in files if p.startswith(prefix)):
            digest.update(path[len(prefix):].encode() + b'\0' + hashlib.sha256(read(path)).hexdigest().encode() + b'\n')
        packages[name] = {'version': lock[prefix[:-1]]['version'], 'sha256': digest.hexdigest()}
    return {'schema': 1, 'packages': packages, 'legacy': json.loads((SOURCE / 'legacy-2.0.1.json').read_bytes())}


def verify(archive, source=SOURCE):
    manifest, lock = metadata(source)
    with zipfile.ZipFile(archive) as bundle:
        files = bundle.namelist()
        check(files[0] == MARKER and len(set(files)) == len(files), 'invalid plugin index')
        check(json.loads(bundle.read(MARKER)) == managed_record(lock, files, bundle.read), 'plugin fingerprint mismatch')
        check(json.loads(bundle.read('package.json')) == manifest, 'wrong web profile')
        check(bundle.read('cordis.patch.yml').strip() == b'[]', 'non-empty initial user patch')
        check(b'autoInstallPeers: false' in bundle.read('pnpm-workspace.yaml'), 'Core peers must come from the engine')
        for directory, pin in lock.items():
            if not directory:
                continue
            package = json.loads(bundle.read(directory + '/package.json'))
            name = directory.removeprefix('node_modules/')
            check(package['name'] == name and package['version'] == pin['version'], f'wrong dependency {directory}')
            for key in ('license', 'engines', 'peerDependencies', 'dependencies'):
                check(package.get(key) == pin.get(key), f'package metadata mismatch: {name} {key}')
            if name in manifest['dependencies']:
                check(package['repository']['url'] == f'git+https://github.com/KouzakiUmi/{name}.git',
                      f'unexpected upstream: {name}')
                patch = package['dsh']['bundle']['patch'].removeprefix('./')
                check(patch == 'cordis.patch.yml', f'unexpected bundle entry: {name}')
                check(bundle.read(directory + '/' + patch), f'missing bundle for {name}')
            check(bundle.read(directory + '/LICENSE'), f'missing license for {name}')
        check(bundle.read('node_modules/dsh-unified-router/NOTICE.md'), 'missing router notices')
        check(bundle.read('node_modules/playwright-core/NOTICE'), 'missing Playwright NOTICE')
        check(bundle.read('node_modules/playwright-core/ThirdPartyNotices.txt'), 'missing Playwright notices')
        check(bundle.testzip() is None, 'corrupt plugin archive')
    print('Offline web plugins:', ', '.join(f'{k}@{v}' for k, v in manifest['dependencies'].items()))


def build(source=SOURCE):
    _, lock = metadata(source)
    # npm sees only the lock and manifest. A developer's node_modules, credentials
    # or locally edited plugins must never enter the Android distribution.
    with tempfile.TemporaryDirectory(prefix='dsh-pocket-') as temp:
        work = Path(temp)
        for name in ('package.json', 'package-lock.json'):
            shutil.copyfile(source / name, work / name)
        subprocess.run([NPM, 'ci', *NPM_FLAGS], cwd=work, check=True)
        files = []
        for directory in sorted(filter(None, lock)):
            for file in (work / directory).rglob('*'):
                path = file.relative_to(work).as_posix()
                check(not file.is_symlink() and '\\' not in path and 'node_modules' not in path.split('/')[2:],
                      f'unexpected plugin path: {path}')
                if file.is_file():
                    files.append(path)
        record = managed_record(lock, files, lambda path: (work / path).read_bytes())
        output = work / ASSET.name
        with zipfile.ZipFile(output, 'w') as bundle:
            def put(name, data):
                entry = zipfile.ZipInfo(name)
                entry.compress_type = zipfile.ZIP_DEFLATED
                entry.create_system = 3
                entry.external_attr = 0o100644 << 16
                bundle.writestr(entry, data)

            put(MARKER, json.dumps(record, sort_keys=True).encode())
            put('package.json', (source / 'package.json').read_bytes())
            # Match the RC1 initProfile defaults on disk for offline installs.
            put('cordis.patch.yml', b'[]\n')
            put('pnpm-workspace.yaml', b'packages:\n  - .\n\nnodeLinker: hoisted\nautoInstallPeers: false\n')
            for path in sorted(files):
                put(path, (work / path).read_bytes())
        verify(output, source)
        ASSET.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(output, ASSET)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check-apk', type=Path)
    parser.add_argument('--source', type=Path, default=SOURCE)
    args = parser.parse_args()
    if args.check_apk:
        with zipfile.ZipFile(args.check_apk) as apk:
            data = apk.read('assets/' + ASSET.name)
            check(data == ASSET.read_bytes(), 'APK contains a different plugin archive')
            verify(io.BytesIO(data), args.source)
    else:
        build(args.source)


if __name__ == '__main__':
    main()
