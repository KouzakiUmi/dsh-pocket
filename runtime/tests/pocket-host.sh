#!/usr/bin/env bash
# Linux CI only. Exercise the same Core lock and Android patch chain as the APK.
set -euo pipefail
cd "$(dirname "$0")/../.."
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
export DSH_PREFIX="$work/dsh"
mkdir "$DSH_PREFIX"
version=$(python3 -I -c 'import runpy; print(runpy.run_path("runtime/build-root-from-r20.py")["VERSION"])')
cp "runtime/locks/dsh-$version"/package*.json "$DSH_PREFIX/"
npm ci --prefix "$DSH_PREFIX" --ignore-scripts --no-fund --no-audit --registry=https://registry.npmjs.org
DSH_FILE_OPERATIONS_ORIGINAL_DIR="$DSH_PREFIX/node_modules/@deepseek-ai/dsh-util-file-operations/lib" \
  python3 -I runtime/tests/test_patch_dsh.py
DSH_DELETION_SOURCE="$DSH_PREFIX" python3 -I runtime/tests/test_session_deletion_generator.py
python3 -I runtime/tests/test_web_boot_module.py
python3 -I runtime/tests/test_runtime_layers.py
python3 -I runtime/tests/test_android_recipe.py
python3 -I runtime/tests/test_provider_discovery_generator.py
python3 -I runtime/lib/rtbuild.py patch-dsh --prefix "$DSH_PREFIX" --target android \
  --dsh-version "$version" --patches runtime/patches --target-report "$work/report.json"
node runtime/tests/root-telemetry.mjs "$DSH_PREFIX"
node --test runtime/tests/profile-telemetry-compose.test.mjs
# Leave the checkout untouched and let the media tests resolve this exact host.
mkdir "$DSH_PREFIX/media"
cp -R runtime/media/dsh-media "$DSH_PREFIX/media/"
ln -s "$PWD/runtime/locks" "$DSH_PREFIX/locks"
DSH_TEST_PREFIX="$DSH_PREFIX" node --test --test-timeout=60000 runtime/tests/phone-skills-host.test.mjs \
  runtime/tests/model-catalog.test.mjs \
  runtime/tests/credentials-numeric-refs.test.mjs runtime/tests/bridge-speech-auth-runtime.test.mjs \
  runtime/tests/preset-delegation.test.mjs runtime/tests/plugin-compatibility-exact-version.test.mjs \
  runtime/tests/plugin-config-lifecycle.test.mjs sdk/plugin-kit/test/host-compatibility.test.js \
  runtime/tests/web-empty-reply-notice.test.mjs runtime/tests/web-composer-mobile-newline.test.mjs \
  runtime/tests/settings-media-compat.test.mjs runtime/tests/fs-line-style.test.mjs \
  runtime/tests/fs-text-bom.test.mjs runtime/tests/fs-exec-host-format.test.mjs \
  "$DSH_PREFIX/media/dsh-media/test/compatibility.test.js"
node --test --test-name-pattern='strips removed profile keys' runtime/tests/local-web-profile.test.mjs

# Cover both the v2-to-v3 schedule migration and reopening the previous Pocket release.
for previous in 0.3.0-rc.4 0.4.0-rc.1; do
  export DSH_OLD_PREFIX="$work/$previous"
  mkdir "$DSH_OLD_PREFIX"
  cp "runtime/locks/dsh-$previous"/package*.json "$DSH_OLD_PREFIX/"
  npm ci --prefix "$DSH_OLD_PREFIX" --ignore-scripts --no-fund --no-audit --prefer-offline --registry=https://registry.npmjs.org
  node --test --test-timeout=60000 runtime/tests/runtime-upgrade-sessions-schedule-live.mjs
done
