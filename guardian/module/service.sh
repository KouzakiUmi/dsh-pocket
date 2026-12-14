#!/system/bin/sh
module=${0%/*}
. "$module/cleanup.sh" || exit 1
LOG=$LOCKDIR/boot-cleanup.log
(
  # The marker and guest filesystem both live in credential-encrypted storage.
  until [ "$(getprop sys.user.0.ce_available)" = true ]; do sleep 2; done
  cleanup_current boot
  sh "$module/guest-tmp.sh" --clean >> "$LOG" 2>&1
) &
