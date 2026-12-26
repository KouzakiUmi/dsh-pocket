#!/usr/bin/env bash
# Launch the isolated arm64 Android debug package (.rootdev).
#
#   tooling/dev-run.sh                build, install and launch
#   tooling/dev-run.sh --restart      restart the installed debug package
#   tooling/dev-run.sh --no-build     install the previous debug APK and launch
#   tooling/dev-run.sh --wifi         move adb to Wi-Fi first
#   tooling/dev-run.sh -s SERIAL      select the device
#
# Installs only with adb install -r. A failed install never triggers uninstall.
# Use Android Studio to attach a debugger to the running app.
# Windows toolchain overrides are DSH_ANDROID_TOOLS and DSH_PYTHON.
set -euo pipefail

ROOT=$(CDPATH= cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
APP="$ROOT/app"
PKG=io.github.kouzakiumi.dsh_pocket.rootdev
APK="$APP/build/app/outputs/apk/arm64/debug/app-arm64-debug.apk"

usage() { sed -n '2,12p' "${BASH_SOURCE[0]}" | sed 's/^# \{0,1\}//'; }
die() { echo "dev-run: $*" >&2; exit 1; }

serial='' build=1 install=1 wifi=0
while (($#)); do
  case "$1" in
    -s) serial=${2:?-s needs a serial}; shift 2 ;;
    --restart) build=0 install=0; shift ;;
    --attach) die "--attach required Flutter. Use --restart and attach the Android Studio debugger." ;;
    --no-build) build=0; shift ;;
    --wifi) wifi=1; shift ;;
    -h | --help) usage; exit 0 ;;
    *) usage >&2; die "unknown option: $1" ;;
  esac
done

# --- the toolchain (a Windows machine has none of it on PATH)
tools=${DSH_ANDROID_TOOLS:-/d/Tools/android}
to_native() { if command -v cygpath >/dev/null; then cygpath -w "$1"; else echo "$1"; fi; }
if [[ -d $tools/sdk ]]; then
  JAVA_HOME=$(to_native "$tools/jdk-17")
  ANDROID_HOME=$(to_native "$tools/sdk")
  GRADLE_USER_HOME=$(to_native "$tools/gradle-home")
  export JAVA_HOME ANDROID_HOME GRADLE_USER_HOME ANDROID_SDK_ROOT=$ANDROID_HOME
  PATH="$tools/jdk-17/bin:$tools/sdk/platform-tools:$PATH"
fi
export PATH
# Git Bash can find the Windows Store stub for python3.
if [[ -n ${WINDIR:-} ]]; then
  py=${DSH_PYTHON:-$HOME/.workbuddy/binaries/python/envs/default/Scripts/python.exe}
  if [[ -x $py ]]; then
    export DSH_DEV_PY=$py
    python3() { "$DSH_DEV_PY" "$@"; }
    export -f python3
  fi
fi
command -v adb >/dev/null || die "adb not found"

# --- the device
devices() { adb devices | tr -d '\r' | awk 'NR > 1 && $2 == "device" { print $1 }'; }
if [[ -z $serial ]]; then
  found=$(devices)
  [[ -n $found ]] || die "no device: connect the phone, or pair it with adb pair"
  (($(wc -l <<<"$found") == 1)) || die "more than one device, pick with -s: $(tr '\n' ' ' <<<"$found")"
  serial=$found
fi

if ((wifi)); then
  ip=$(adb -s "$serial" shell ip route | awk '/ src / { for (i = 1; i < NF; i++) if ($i == "src") print $(i + 1) }' | head -n 1 | tr -d '\r')
  [[ -n $ip ]] || die "the phone has no IP address: is Wi-Fi on?"
  adb -s "$serial" tcpip 5555 >/dev/null
  sleep 2
  adb connect "$ip:5555"
  serial="$ip:5555"
  # adb connect succeeds on an unauthorized phone too, and it can take a moment to settle.
  for _ in 1 2 3 4 5; do
    grep -qxF "$serial" <<<"$(devices)" && break
    sleep 1
  done
  grep -qxF "$serial" <<<"$(devices)" ||
    die "cannot reach $serial over Wi-Fi: check the network and the phone's authorization prompt"
  echo "dev-run: on Wi-Fi as $serial; the cable can go"
fi
phone() { adb -s "$serial" "$@"; }

installed_since() {
  phone shell dumpsys package "$PKG" | sed -n 's/^ *firstInstallTime=//p' | head -n 1 | tr -d '\r'
}

# --- build and install
if ((build)); then
  "$ROOT/tooling/build-apk.sh" --debug -f arm64 --keep-daemon
fi
if ((install)); then
  [[ -f $APK ]] || die "no debug APK at $APK: run without --no-build"
  # Check even a pre-existing APK before asking adb to install anything.
  aapt2=$(command -v aapt2 || (cd "$ROOT/tooling" &&
    python3 -B -c 'from release_assets import find_aapt2; print(find_aapt2() or "", end="")'))
  [[ -n $aapt2 ]] || die "aapt2 is required to verify the debug APK before installation"
  badge=$("$aapt2" dump badging "$APK" | tr -d '\r') || die "could not read the debug APK manifest"
  [[ $badge == "package: name='$PKG' "* ]] && grep -qx 'application-debuggable' <<<"$badge" ||
    die "expected a debuggable $PKG APK"
  before=$(installed_since)
  if ! phone install -r "$APK"; then
    die "install did not report success; the phone may already have updated. Reconnect and check the installed build before retrying. Check the debug signing key. Never uninstall to get past this: the app's data goes with it."
  fi
  after=$(installed_since)
  [[ -z $before || $before == "$after" ]] || die "first install time moved ($before -> $after): the app was reinstalled"
fi
# Recheck the installed package before a restart, including --restart alone.
package=$(phone shell dumpsys package "$PKG" | tr -d '\r')
grep -Eq 'flags=\[.*DEBUGGABLE' <<<"$package" ||
  die "the build on the phone isn't a debug build: run without --restart"
phone shell am force-stop "$PKG"
phone shell monkey -p "$PKG" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
