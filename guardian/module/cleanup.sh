#!/system/bin/sh
# Shared by the module button and boot hook. Never operate on sibling app identities.
PATH=/system/bin:/system/xbin
BASE=io.github.kouzakiumi.dsh_pocket
DATA=/data/user/0
LOCKDIR=/data/adb/dsh-pocket
MARKER=personal-root-session.active

say() {
  echo "$1"
  echo "$(date '+%Y-%m-%d %H:%M:%S') $1" >> "$LOG"
}

take_engine_lock() {
  local lock perm fd_identity path_identity
  lock=$1
  # Native acquire_lock() requires a root-owned directory with no group/other write access.
  [ -d "$LOCKDIR" ] && [ ! -L "$LOCKDIR" ] && [ "$(stat -c %u "$LOCKDIR")" = 0 ] || return 3
  perm=$(stat -c %a "$LOCKDIR") || return 3
  case "$perm" in *[2367]?|*[2367]) say "$pkg 的锁目录可被其他用户写入，保留标记"; return 3 ;; esac
  if [ -e "$lock" ] || [ -L "$lock" ]; then
    [ -f "$lock" ] && [ ! -L "$lock" ] && [ "$(stat -c '%u:%a:%h' "$lock")" = 0:600:1 ] || {
      say "$pkg 的专用锁元数据异常，保留标记"; return 3
    }
  fi
  # A denied first launch may leave a marker before the native binary has ever created the lock.
  # The parent is protected above. Open without truncating, and never unlink or replace this inode.
  umask 077
  exec 9<>"$lock" || return 3
  fd_identity=$(stat -Lc '%d:%i:%u:%a:%h' /proc/self/fd/0 <&9) || return 3
  path_identity=$(stat -c '%d:%i:%u:%a:%h' "$lock") || return 3
  case "$fd_identity" in *:0:600:1) ;; *) say "$pkg 的锁元数据异常，保留标记"; return 3 ;; esac
  [ "$fd_identity" = "$path_identity" ] || {
    say "$pkg 的专用锁身份异常，保留标记"; return 3
  }
  # flock uses the same Linux open-file-description lock as root-session; fd 9 stays open until return.
  # Android mksh marks high numbered fds close-on-exec. Pass the same open description on stdin.
  flock -xn 0 <&9 || { say "$pkg 的专用锁仍被占用或无法加锁，保留标记"; return 2; }
}

cleanup_one() (
  pkg=$1
  lock=$LOCKDIR/$2
  data=$DATA/$pkg
  runtime=$data/files/runtime
  auth="$runtime/rootfs/root/.dsh/.credentials.yaml.lock"
  [ -e "$runtime/$MARKER" ] || [ -L "$runtime/$MARKER" ] || [ -e "$auth" ] || [ -L "$auth" ] || return 0

  uid=$(printf '%s\n' "$installed" | awk -v p="package:$pkg" '$1 == p && $2 ~ /^uid:[0-9]+$/ {sub(/^uid:/,"",$2); print $2}')
  case "$uid" in ''|*[!0-9]*) say "$pkg 未确认安装 UID，保留标记"; return 3 ;; esac
  [ "$uid" -ge 10000 ] && [ "$uid" -lt 100000 ] || { say "$pkg 的用户 0 UID 异常，保留标记"; return 3; }
  for dir in "$data" "$data/files" "$runtime"; do
    [ -d "$dir" ] && [ ! -L "$dir" ] && [ "$(stat -c %u "$dir")" = "$uid" ] || {
      say "$pkg 的私有目录属主或类型异常，保留标记"; return 3
    }
  done
  if [ -e "$runtime/$MARKER" ] || [ -L "$runtime/$MARKER" ]; then
    cleanup_marker || return $?
  fi
  [ -e "$auth" ] || [ -L "$auth" ] || return 0
  # The fixed helper takes its own engine lock, drops privileges and checks the writer lease.
  result=$("$LOCKDIR/root-session" --recover-credential-lock "$uid")
  case "$?" in
    0) case "$result" in
         removed) say "$pkg 已清理无写入者的空鉴权锁" ;;
         recorded) say "$pkg 鉴权锁已有记录，交由引擎处理" ;;
       esac ;;
    2) say "$pkg 引擎或鉴权写入仍在运行，保留鉴权锁"; return 2 ;;
    *) say "$pkg 无法安全回收鉴权锁，保留文件"; return 3 ;;
  esac
)

# Keep fd 9 scoped to this subshell. Credential recovery must also work without a marker.
cleanup_marker() (
  cd -P "$runtime" || return 3
  [ -f "$MARKER" ] && [ ! -L "$MARKER" ] || { say "$pkg 的标记不是普通文件，保留"; return 3; }
  identity=$(stat -c '%u:%a:%h:%d:%i:%Y:%Z' "$MARKER") || return 3
  case "$identity" in "$uid:600:1:"*) ;; *) say "$pkg 的标记属主、模式或链接数异常，保留"; return 3 ;; esac
  ctime=${identity##*:}
  before_ctime=${identity%:*}
  mtime=${before_ctime##*:}
  prior_boot=false
  if [ "$mtime" -lt "$boot" ] && [ "$ctime" -lt "$boot" ]; then
    prior_boot=true
  elif [ "$mode" = boot ]; then
    return 0
  fi

  take_engine_lock "$lock" || return $?
  # A process started in this boot cannot own a marker left by an earlier boot.
  if [ "$prior_boot" = false ]; then
    uids=$(/system/bin/toybox ps -A -o UID) || { say "$pkg 无法查询运行的 UID，保留标记"; return 3; }
    printf '%s\n' "$uids" | awk -v u="$uid" '
      NR == 1 {if ($1 != "UID") bad=1; next}
      NF {if ($1 !~ /^[0-9]+$/) bad=1; else seen=1; if ($1 == u) busy=1}
      END {exit ((!seen || bad) ? 3 : (busy ? 2 : 0))}'
    status=$?
    case "$status" in
      0) ;;
      2) say "$pkg 仍有进程，请先停止这个包；保留标记"; return 2 ;;
      *) say "$pkg 的进程状态无法确认，保留标记"; return 3 ;;
    esac
    # The app can exit while its root helper is between marker validation and taking the lock.
    /system/bin/toybox pgrep -f -u 0 "^/data/adb/dsh-pocket/root-session $uid " >/dev/null
    case "$?" in
      1) ;;
      0) say "$pkg 的原生看护仍在启动或收尾，保留标记"; return 2 ;;
      *) say "$pkg 的原生看护状态无法确认，保留标记"; return 3 ;;
    esac
  fi
  [ "$(stat -c '%u:%a:%h:%d:%i:%Y:%Z' "$MARKER")" = "$identity" ] && [ ! -L "$MARKER" ] || {
    say "$pkg 的标记在检查期间变化，保留"; return 3
  }
  rm "$MARKER" || { say "$pkg 的遗留标记清理失败"; return 4; }
  say "$pkg 已清理空闲会话的遗留标记"
)

cleanup_current() {
  mode=$1
  case "$mode" in boot|manual) ;; *) return 3 ;; esac
  boot=$(awk '$1 == "btime" { print $2 }' /proc/stat)
  case "$boot" in ''|0|*[!0-9]*) say "无法确认开机时间，保留全部标记"; return 3 ;; esac
  installed=$(cmd package list packages -U --user 0 "$BASE") || { say "包管理器不可用，保留全部标记"; return 3; }
  cleanup_one "$BASE" engine.lock
}
