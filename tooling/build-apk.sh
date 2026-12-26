#!/usr/bin/env bash
# Build DSH Pocket with the Android Gradle project.
#
#   tooling/build-apk.sh                    arm64 release
#   tooling/build-apk.sh --debug -f x64     emulator debug package (.rootdev)
#   tooling/build-apk.sh -f all --dry-run   show both commands with one versionCode
#
#   -f, --flavor arm64|x64|all     default arm64
#   --release | --debug            default release
#   -n, --build-number N           2..2100000000, default UTC+8 build minute
#   --build-name X.Y.Z             default app/pubspec.yaml without its +N placeholder
#   --side                         separate .test release
#   --run                          separate .run preview release
#   --keep-daemon                  allow Gradle daemon reuse
#   --dry-run                      print commands without building
#
# Gradle owns signing. DSH_ROOT_RELEASE=1 requires the configured release key
# and excludes side/run packages. Prepare runtime/out/<abi> before a release.
set -euo pipefail

ROOT=$(CDPATH= cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
APP="$ROOT/app"
OUT="$APP/build/app/outputs/apk"

usage() { sed -n '2,/^set -/ { /^#/s/^# \{0,1\}//p; }' "${BASH_SOURCE[0]}"; }
die() { echo "build-apk: $*" >&2; exit 1; }

flavor=arm64 mode=release code='' name='' dry=0 keep_daemon=0
side=0 run=0
while (($#)); do
  case "$1" in
    -f | --flavor) flavor=${2:?--flavor needs a value}; shift 2 ;;
    --flavor=*) flavor=${1#*=}; shift ;;
    --release | --debug) mode=${1#--}; shift ;;
    -n | --build-number) code=${2:?--build-number needs a number}; shift 2 ;;
    --build-number=*) code=${1#*=}; [[ -n $code ]] || die "--build-number needs a number"; shift ;;
    --build-name) name=${2:?--build-name needs a version}; shift 2 ;;
    --build-name=*) name=${1#*=}; [[ -n $name ]] || die "--build-name needs a version"; shift ;;
    --keep-daemon) keep_daemon=1; shift ;;
    --side) side=1; shift ;;
    --run) run=1; shift ;;
    --dry-run) dry=1; shift ;;
    -h | --help) usage; exit 0 ;;
    -t | --target | --target=* | --target-platform* | --profile | --dart-* | --split-per-abi)
      die "${1%%=*} is a Flutter option. Native Android builds use --debug or --release and --flavor." ;;
    --beta | --no-star | --no-companion)
      die "$1 is obsolete. Native Android has no beta token, star prompt or companion pack build flag." ;;
    --) die "Extra build flags are unsupported. Use the script options or invoke native/gradlew directly." ;;
    *) die "unknown option: ${1%%=*}. See --help." ;;
  esac
done

case "$flavor" in
  arm64 | x64) flavors=("$flavor") ;;
  all) flavors=(arm64 x64) ;;
  *) die "flavor is arm64, x64 or all: $flavor" ;;
esac

# The channel and debug suffix must agree with app/android/app/build.gradle.kts.
package=io.github.kouzakiumi.dsh_pocket
((side && run)) && die "--run cannot be combined with --side"
unset DSH_SIDE_BUILD DSH_RUN_BUILD
if ((side || run)); then
  [[ $mode == release ]] || die "--side and --run require --release"
  [[ ${DSH_ROOT_RELEASE:-} != 1 ]] || die "DSH_ROOT_RELEASE cannot be combined with --side or --run"
  if ((run)); then
    export DSH_RUN_BUILD=1
    package+=.run
  else
    export DSH_SIDE_BUILD=1
    package+=.test
  fi
elif [[ $mode == debug ]]; then
  package+=.rootdev
fi

if [[ -z $name ]]; then
  name=$(sed -n 's/^version:[[:space:]]*\([^+[:space:]]*\).*/\1/p' "$APP/pubspec.yaml")
fi
[[ $name =~ ^[0-9]+\.[0-9]+\.[0-9]+(-[0-9A-Za-z.-]+)?$ ]] || die "not a version name: '$name'"

if [[ -z $code ]]; then
  code=$(python3 "$ROOT/tooling/build_number.py" | tr -d '\r')
else
  [[ $code =~ ^[0-9]+$ ]] || die "build number is a positive integer: $code"
  python3 "$ROOT/tooling/build_number.py" --check "$code" || exit 1
  code=$((10#$code))
  ((code != 1)) || die "build number 1 is reserved for the pubspec placeholder"
fi
when=$(python3 "$ROOT/tooling/build_number.py" --decode "$code" 2>/dev/null || echo "custom")
echo "$package $name ($code, $when) · $mode · ${flavors[*]}"

if ((!dry)); then
  # Check every selected ABI before starting any build. UI-only debug builds
  # can run without the guest runtime.
  if [[ $mode == release ]]; then
    python3 -I "$ROOT/tooling/check_runtime_bundle.py" "${flavors[@]}"
  fi
  if [[ -f $ROOT/tooling/env.sh && -z ${JAVA_HOME:-} ]] && ! command -v java >/dev/null 2>&1; then
    source "$ROOT/tooling/env.sh"
  fi
  if ! python3 -I "$ROOT/runtime/tawcroot/build.py"; then
    [[ $mode == release ]] && die "tawcroot: libtawcroot.so did not build"
    rm -rf "$ROOT/runtime/out-tawcroot" # Never package a stale library.
    echo "build-apk: building without libtawcroot.so. The tawcroot launch option will be unavailable." >&2
  fi
  if [[ $mode == release && ${DSH_ROOT_RELEASE:-} == 1 ]]; then
    # The native app packages both archives directly. Prepare them once for all selected ABIs.
    ndk=$(cd "$ROOT/runtime/tawcroot" && python3 -B -c 'import build; print(build.default_ndk(build.RUNTIME))')
    python3 -I "$ROOT/guardian/build.py" --ndk "$ndk" --output "$APP/assets/guardian/dsh-pocket-guardian.zip"
    plugins=${POCKET_PLUGIN_SNAPSHOT:-$ROOT/tooling/pocket-plugins}
    plugins=$(realpath "$plugins")
    seed="$APP/android/app/src/main/assets/dsh-pocket-plugins.zip"
    if [[ ! -s $seed || $plugins/package-lock.json -nt $seed || $plugins/package.json -nt $seed ]]; then
      python3 -I "$ROOT/tooling/bundle_plugins.py" --source "$plugins"
    fi
  fi
  aapt2=$(command -v aapt2 || (cd "$ROOT/tooling" &&
    python3 -B -c 'from release_assets import find_aapt2; print(find_aapt2() or "", end="")'))
  [[ -n $aapt2 ]] || echo "build-apk: aapt2 missing. APK identity and version readback skipped." >&2
fi

cd "$ROOT"
for f in "${flavors[@]}"; do
  case $f in arm64) variant=Arm64 ;; x64) variant=X64 ;; esac
  case $mode in release) variant+=Release ;; debug) variant+=Debug ;; esac
  cmd=(bash native/gradlew -p app/android ":app:assemble$variant"
       "-PpocketVersionName=$name" "-PpocketVersionCode=$code")
  ((keep_daemon)) || cmd+=(--no-daemon)
  ((side)) && printf 'DSH_SIDE_BUILD=1 '
  ((run)) && printf 'DSH_RUN_BUILD=1 '
  [[ ${DSH_ROOT_RELEASE:-} == 1 ]] && printf 'DSH_ROOT_RELEASE=1 '
  printf '%s\n' "${cmd[*]}"
  ((dry)) && continue
  "${cmd[@]}"
  apk="$OUT/$f/$mode/app-$f-$mode.apk"
  [[ -s $apk ]] || die "$f: no APK at $apk"
  if [[ $mode == release ]]; then
    python3 -I "$ROOT/tooling/check_apk_jni.py" "$apk" || die "$f: see proguard-rules.pro"
    if [[ ${DSH_ROOT_RELEASE:-} == 1 ]]; then
      python3 -I "$ROOT/tooling/bundle_plugins.py" --source "$plugins" --check-apk "$apk"
    fi
  fi
  if [[ -n $aapt2 ]]; then
    badge=$("$aapt2" dump badging "$apk" | sed -n '/^package:/p') || die "$f: could not read APK manifest"
    [[ $badge == "package: name='$package' "* && $badge == *"versionCode='$code'"* && $badge == *"versionName='$name'"* ]] ||
      die "$f: APK says ${badge:-nothing}. Expected $package $name+$code."
  fi
  echo "${apk#"$ROOT/"}"
done
