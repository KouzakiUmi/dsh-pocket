#!/usr/bin/env bash
# Sourced after setup. Only independent test commands may defer failure.
failed_suites=()

run_suite() {
  local name=$1 status=0
  shift
  printf '::group::%s\n' "$name"
  "$@" || status=$?
  printf '::endgroup::\n'
  if (( status != 0 )); then
    printf '::error::%s failed (exit %d)\n' "$name" "$status"
    # Missing tools, signals and cancellation must not launch more work.
    if (( status >= 126 )); then return "$status"; fi
    failed_suites+=("$name (exit $status)")
  fi
}

finish_suites() {
  if (( ${#failed_suites[@]} )); then
    printf 'Failed suites:\n'
    printf ' - %s\n' "${failed_suites[@]}"
    if [[ -n ${GITHUB_STEP_SUMMARY:-} ]]; then
      printf '### Failed suites\n\n' >> "$GITHUB_STEP_SUMMARY"
      printf -- '- %s\n' "${failed_suites[@]}" >> "$GITHUB_STEP_SUMMARY"
    fi
    return 1
  fi
}
