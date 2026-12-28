#!/usr/bin/env python3
"""Freeze the three upstream npm releases once per Pocket build, outside the checkout."""
import argparse
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parent))
from bundle_plugins import NPM, NPM_FLAGS, PLUGINS, REGISTRY, ROOT, check, check_pin, metadata


def write_json(path, value):
    path.write_text(json.dumps(value, indent=2) + '\n', encoding='utf-8', newline='\n')


def version(text):
    return tuple(map(int, text.split('.')))


def fetch(name, tag, work):
    raw = subprocess.check_output([NPM, 'view', f'{name}@{tag}', '--json', '--registry=' + REGISTRY,
                                   '--fetch-retries=2', '--fetch-timeout=20000'], cwd=work, timeout=125)
    info = json.loads(raw)
    check(info['name'] == name and (tag == 'latest' or tag == info['version']), 'unexpected registry identity')
    if name in PLUGINS:
        check(info['repository']['url'] == f'git+https://github.com/KouzakiUmi/{name}.git',
              f'unexpected upstream: {name}')
        check(info['dsh']['bundle']['patch'] == './cordis.patch.yml', f'unknown plugin layout: {name}')
    check(not any(info.get(k) for k in ('optionalDependencies', 'bundleDependencies', 'bundledDependencies')),
          f'unreviewed dependencies: {name}')
    check(not set(info.get('scripts', {})) & {'preinstall', 'install', 'postinstall'},
          f'install scripts require review: {name}')
    # Only the reviewed flat graph is allowed. Never ask npm to resolve a remote
    # manifest's Git, file: or arbitrary tarball specifications.
    pin = {k: info[k] for k in ('version', 'license', 'engines', 'peerDependencies', 'peerDependenciesMeta',
                               'dependencies', 'bin', 'deprecated') if k in info}
    pin.update(resolved=info['dist']['tarball'], integrity=info['dist']['integrity'])
    return pin


def select(name, base, candidate, compatible):
    if candidate.get('deprecated') or '-' in candidate['version']:
        return base, 'latest is deprecated or prerelease'
    check_pin(name, candidate)
    if version(candidate['version']) <= version(base['version']):
        if candidate['version'] == base['version']:
            check(candidate['integrity'] == base['integrity'], f'upstream digest changed: {name}')
            return base, 'current'
        return base, 'no downgrade'
    if not compatible(candidate):
        return base, 'latest incompatible with runtime'
    return candidate, 'updated'


def runtime_checker(runtime, work):
    # Reuse Core's exact semver pin, not an arbitrary module from the build host.
    dsh, node = runtime['dshVersion'], runtime['nodeVersion']
    core = ROOT / 'runtime/locks' / ('dsh-' + dsh) / 'package-lock.json'
    pin = json.loads(core.read_bytes())['packages']['node_modules/semver']
    tools = work / 'tools'
    tools.mkdir()
    manifest = {'name': 'pocket-build-tools', 'version': '1.0.0', 'dependencies': {'semver': pin['version']}}
    write_json(tools / 'package.json', manifest)
    write_json(tools / 'package-lock.json', {'lockfileVersion': 3, 'packages': {'': manifest, 'node_modules/semver': pin}})
    subprocess.run([NPM, 'ci', *NPM_FLAGS], cwd=tools, check=True)

    def compatible(package):
        result = subprocess.run(['node', ROOT / 'tooling/plugin_compat.cjs', tools / 'node_modules/semver',
                                 dsh, node, json.dumps(package)], check=True, capture_output=True, text=True)
        return json.loads(result.stdout)
    return compatible


def resolve(output, runtime):
    manifest, lock = metadata()
    output.mkdir(parents=True, exist_ok=False)
    rows = ['### Pocket bundled plugins', '', '| Package | Baseline | Selected | Decision |', '|---|---|---|---|']
    with tempfile.TemporaryDirectory() as temp:
        work = Path(temp)
        compatible = runtime_checker(runtime, work)
        for name in sorted(PLUGINS):
            key = 'node_modules/' + name
            base = lock[key]
            selected, reason = select(name, base, fetch(name, 'latest', work), compatible)
            check(compatible(selected), f'no compatible pin: {name}')
            lock[key] = selected
            manifest['dependencies'][name] = selected['version']
            rows.append(f"| {name} | {base['version']} | {selected['version']} | {reason} |")
        # Subusage alone may bring the exact Playwright version it declares.
        pw = 'node_modules/playwright-core'
        required = lock['node_modules/dsh-subusage']['dependencies']['playwright-core']
        if required != lock[pw]['version']:
            check(re.fullmatch(r'[0-9]+\.[0-9]+\.[0-9]+', required) and version(required) > version(lock[pw]['version']),
                  'Playwright must be an exact, non-decreasing release')
            lock[pw] = fetch('playwright-core', required, work)
        check_pin('playwright-core', lock[pw])
        check(compatible(lock[pw]) and not lock[pw].get('deprecated'), 'Playwright incompatible with runtime')
        lock['']['dependencies'] = manifest['dependencies']
        write_json(output / 'package.json', manifest)
        write_json(output / 'package-lock.json', {'name': manifest['name'], 'version': manifest['version'],
                   'lockfileVersion': 3, 'requires': True, 'packages': lock})
        metadata(output)
    report = '\n'.join(rows) + '\n'
    print(report)
    if os.environ.get('GITHUB_STEP_SUMMARY'):
        with open(os.environ['GITHUB_STEP_SUMMARY'], 'a', encoding='utf-8') as summary:
            summary.write(report)


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--out', type=Path, required=True)
    args = parser.parse_args()
    runtime = ROOT / 'runtime/out/arm64-v8a/assets/runtime/manifest.json'
    resolve(args.out, json.loads(runtime.read_bytes()))
