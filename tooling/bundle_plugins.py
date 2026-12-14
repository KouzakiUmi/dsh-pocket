#!/usr/bin/env python3
"""Build or verify the Android offline web profile. No installed user profile is read."""
import argparse
import io
import json
from pathlib import Path
import shutil
import subprocess
import tempfile
import zipfile

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'tooling/pocket-plugins'
ASSET = ROOT / 'app/android/app/src/main/assets/dsh-pocket-plugins.zip'
BASE_BUNDLES = ['@deepseek-ai/dsh-base', '@deepseek-ai/dsh-web-app']


def check(condition, message):
    if not condition:
        raise ValueError(message)


def metadata():
    manifest = json.loads((SOURCE / 'package.json').read_bytes())
    lock = json.loads((SOURCE / 'package-lock.json').read_bytes())['packages']
    bundles = manifest['dsh']['profile']['bundles']
    deps = manifest['dependencies']
    check(bundles[:2] == BASE_BUNDLES and sorted(bundles[2:]) == sorted(deps), 'web bundles differ from dependencies')
    check(deps == lock['']['dependencies'], 'outdated plugin package-lock.json')
    for path, pin in lock.items():
        if not path:
            continue
        check(path.startswith('node_modules/') and '..' not in path.split('/'), 'invalid npm dependency')
        check(pin['resolved'].startswith('https://registry.npmjs.org/') and pin['integrity'].startswith('sha512-'),
              f'expected an integrity-pinned npm release for {path}')
        if path.removeprefix('node_modules/') in deps:
            check(pin['version'] == deps[path.removeprefix('node_modules/')], 'plugin version drift')
    return manifest, lock


def verify(archive):
    manifest, lock = metadata()
    with zipfile.ZipFile(archive) as bundle:
        check(json.loads(bundle.read('package.json')) == manifest, 'wrong web profile')
        check(bundle.read('cordis.patch.yml').strip() == b'[]', 'non-empty initial user patch')
        check(b'autoInstallPeers: false' in bundle.read('pnpm-workspace.yaml'), 'Core peers must come from the engine')
        for directory, pin in lock.items():
            if not directory:
                continue
            package = json.loads(bundle.read(directory + '/package.json'))
            name = directory.removeprefix('node_modules/')
            check(package['name'] == name and package['version'] == pin['version'], f'wrong dependency {directory}')
            if name in manifest['dependencies']:
                patch = package['dsh']['bundle']['patch'].removeprefix('./')
                check(bundle.read(directory + '/' + patch), f'missing bundle for {name}')
            check(bundle.read(directory + '/LICENSE'), f'missing license for {name}')
        check(bundle.read('node_modules/dsh-unified-router/NOTICE.md'), 'missing router notices')
        check(bundle.read('node_modules/playwright-core/ThirdPartyNotices.txt'), 'missing Playwright notices')
        check(bundle.testzip() is None, 'corrupt plugin archive')
    print('Offline web plugins:', ', '.join(f'{k}@{v}' for k, v in manifest['dependencies'].items()))


def build():
    _, lock = metadata()
    # npm sees only the lock and manifest. A developer's node_modules, credentials
    # or locally edited plugins must never enter the Android distribution.
    with tempfile.TemporaryDirectory(prefix='dsh-pocket-') as temp:
        work = Path(temp)
        for name in ('package.json', 'package-lock.json'):
            shutil.copyfile(SOURCE / name, work / name)
        subprocess.run([shutil.which('npm') or 'npm', 'ci', '--no-audit', '--no-fund', '--ignore-scripts',
                        '--legacy-peer-deps', '--no-bin-links', '--registry=https://registry.npmjs.org/'],
                       cwd=work, check=True)
        output = work / ASSET.name
        with zipfile.ZipFile(output, 'w') as bundle:
            def put(name, data):
                entry = zipfile.ZipInfo(name)
                entry.compress_type = zipfile.ZIP_DEFLATED
                entry.create_system = 3
                entry.external_attr = 0o100644 << 16
                bundle.writestr(entry, data)

            put('package.json', (SOURCE / 'package.json').read_bytes())
            # Match RC2 initProfile. Core only creates these if package.json is absent.
            put('cordis.patch.yml', b'[]\n')
            put('pnpm-workspace.yaml', b'packages:\n  - .\n\nnodeLinker: hoisted\nautoInstallPeers: false\n')
            for directory in sorted(lock):
                if directory:
                    for file in sorted((work / directory).rglob('*'), key=lambda f: f.as_posix()):
                        check(not file.is_symlink(), f'unexpected symlink {file.name}')
                        if file.is_file():
                            put(file.relative_to(work).as_posix(), file.read_bytes())
        verify(output)
        ASSET.parent.mkdir(exist_ok=True, parents=True)
        shutil.copyfile(output, ASSET)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--check-apk', type=Path)
    args = parser.parse_args()
    if args.check_apk:
        with zipfile.ZipFile(args.check_apk) as apk:
            verify(io.BytesIO(apk.read('assets/' + ASSET.name)))
    else:
        build()


if __name__ == '__main__':
    main()
