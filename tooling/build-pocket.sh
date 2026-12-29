#!/usr/bin/env bash
# Linux x86_64. A disposable key is used unless the caller explicitly selects their own.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
ndk="$ANDROID_HOME/ndk/28.2.13676358"
version=$(sed -n 's/^version: \([0-9.]*\)+.*/\1/p' app/pubspec.yaml)
number=$(python3 -I tooling/build_number.py)
[[ "$version" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]]
export DSH_ROOT_RELEASE=1 DSH_MAVEN_MIRRORS=0
stage=${1:-all}
case "$stage" in all|prepare|assemble|test) ;; *) echo 'Unknown build stage' >&2; exit 2 ;; esac
plugins=${POCKET_PLUGIN_SNAPSHOT:-tooling/pocket-plugins}
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT

if [[ "$stage" == prepare || "$stage" == all ]]; then
  boot=()
  if [[ -n "${POCKET_BOOTSTRAP_APK:-}" ]]; then boot=(--apk "$POCKET_BOOTSTRAP_APK"); fi
  python3 -I tooling/pocket_release.py bootstrap --out "$work/r26" "${boot[@]}"
  python3 -I runtime/build-root-from-r20.py --r26 "$work/r26" --npm-cache "$PWD/runtime/.cache/npm" \
    --out "$PWD/runtime/out/arm64-v8a"
  python3 -I tooling/check_runtime_bundle.py arm64
  python3 -I runtime/tawcroot/build.py --ndk "$ndk"
  python3 -I guardian/build.py --ndk "$ndk" --output app/assets/guardian/dsh-pocket-guardian.zip
  if [[ -n "${POCKET_PLUGIN_SNAPSHOT:-}" ]]; then
    python3 -I tooling/resolve_pocket_plugins.py --out "$plugins"
  fi
  python3 -I tooling/bundle_plugins.py --source "$plugins"
fi

if [[ "$stage" != prepare ]]; then
  if [[ -z "${DSH_ROOT_KEY_PROPERTIES:-}" ]]; then
    mkdir "$work/app"
    keytool -genkeypair -keystore "$work/app/ci.p12" -storepass temporary -keypass temporary \
      -alias temporary -keyalg RSA -keysize 2048 -validity 2 -dname CN=Temporary
    printf '%s\n' storeFile=ci.p12 keyAlias=temporary storePassword=temporary keyPassword=temporary > "$work/key.properties"
    export DSH_ROOT_KEY_PROPERTIES="$work/key.properties"
  else
    DSH_ROOT_KEY_PROPERTIES=$(realpath "$DSH_ROOT_KEY_PROPERTIES")
    export DSH_ROOT_KEY_PROPERTIES
  fi
fi

if [[ "$stage" == assemble || "$stage" == all ]]; then
  bash native/gradlew -p app/android :app:assembleArm64Release \
    "-PpocketVersionName=$version" "-PpocketVersionCode=$number"
  apk=app/build/app/outputs/apk/arm64/release/app-arm64-release.apk
  python3 -I tooling/check_native_apk.py "$apk" --aapt2 "$ANDROID_HOME/build-tools/36.0.0/aapt2" \
    --release-number "$number"
  python3 -I tooling/bundle_plugins.py --source "$plugins" --check-apk "$apk"
  if [[ -n "${GITHUB_OUTPUT:-}" ]]; then
    printf 'version=%s\nnumber=%s\n' "$version" "$number" >> "$GITHUB_OUTPUT"
  fi
  printf 'DSH Pocket %s+%s  %s\n' "$version" "$number" "$apk"
fi

if [[ "$stage" == test || "$stage" == all ]]; then
  # Exercise the packaged guest path repair on a filesystem with POSIX symlinks.
  (
    export POCKET_PLUGIN_SNAPSHOT="$plugins"
    export POCKET_TEST_PLUGINS="$PWD/app/android/app/src/main/assets/dsh-pocket-plugins.zip"
    before="$(realpath "$work")/plugins-before.zip"
    POCKET_TEST_ORIGINAL_OUT="$before" python3 -I tooling/test_pocket_plugins.py PluginReleaseTests.test_packaged_router
    unset POCKET_TEST_PLUGINS_BEFORE
    if [[ -s "$before" ]]; then export POCKET_TEST_PLUGINS_BEFORE="$before"; fi
    # The archive paths are environment variables, not declared Gradle inputs.
    # Rerun only this test task and reject JUnit assumptions for required cases.
    bash native/gradlew -p app/android :app:testArm64DebugUnitTest --rerun \
      --tests '*RuntimeInstallerRecoveryTest' --tests '*RuntimeUpgradeIntegrationTest' --tests '*RuntimeUpgradeCompatibilityTest' --tests '*EngineUpgradeTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.ProfilePatchMigrationTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.DirectLaunchTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.RuntimeLaunchRouteTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.ProotTempFilesTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.RootRestartHandoffTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.DemandWakeLockTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.remote.RemoteWakeLockPolicyTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.NetworkAccessTest' --tests '*VoiceCallServiceStateTest' --tests '*SpeechCaptionReaderTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.files.LegacyDownloadsTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.web.WebFilePolicyTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.AutoRestartPolicyTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.RuntimeNetworkRestartTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.notify.ChatNotifierPolicyTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.notify.LiveActivityPolicyTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.diagnostics.CrashEvidenceTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.diagnostics.EvidenceStoreTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.PocketPluginsTest' \
      --tests 'io.github.kouzakiumi.dsh_pocket.runtime.GuestSetupTest.toolPythonResolvesBundledInterpreterAndPreservesUserInstall'
    python3 -I tooling/test_pocket_plugins.py --check-profile-tests \
      app/build/app/test-results/testArm64DebugUnitTest/TEST-io.github.kouzakiumi.dsh_pocket.runtime.PocketPluginsTest.xml
  )
fi
