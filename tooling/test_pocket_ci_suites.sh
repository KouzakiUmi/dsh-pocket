#!/usr/bin/env bash
# Exercise the exit policy with shell builtins only, never the SDK tools.
set -euo pipefail
cd "$(dirname "$0")"
# shellcheck source=tooling/pocket-ci-suites.sh
source ./pocket-ci-suites.sh
unset GITHUB_STEP_SUMMARY

run_suite clean true
finish_suites
run_suite first false
run_suite middle test 'two words' = 'two words'
run_suite last false
run_suite final true
[[ ${#failed_suites[@]} == 2 ]]
[[ ${failed_suites[0]} == 'first (exit 1)' && ${failed_suites[1]} == 'last (exit 1)' ]]
if finish_suites; then exit 1; fi

cancelled() { return 130; }
status=0
run_suite interrupted cancelled || status=$?
[[ $status == 130 ]]
