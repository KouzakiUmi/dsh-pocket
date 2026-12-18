#!/usr/bin/env bash
# sdkmanager can receive a truncated NDK archive. Retry only SDK installation,
# leaving build, test and signing failures visible to the workflow.
set -eu
install_packages() {
  "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
    'platforms;android-36' 'build-tools;36.0.0' 'ndk;28.2.13676358'
}
install_packages || (sleep 5 && install_packages) || (sleep 15 && install_packages)
