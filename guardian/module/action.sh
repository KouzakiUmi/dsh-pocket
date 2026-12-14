#!/system/bin/sh
. "${0%/*}/cleanup.sh" || exit 1
LOG=$LOCKDIR/manual-cleanup.log
say "检查 DSH Pocket 正式包的会话标记和空鉴权锁，保留运行中的引擎"
cleanup_current manual
