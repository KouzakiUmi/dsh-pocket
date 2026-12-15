#!/system/bin/sh
# A running session retains its mapped inode. Only subsequent starts open the new executable.
BIN="$MODPATH/root-session"
EXPECT="@GUARDIAN_SHA256@"
DIR=/data/adb/dsh-pocket
TARGET="$DIR/root-session"
hash() { sha256sum "$1" | cut -d' ' -f1; }
known_predecessor() {
  # Official release10 and release11 build variants. Add the current
  # release hash here before shipping a future native binary change.
  case "$1" in
    54ebfbc0bfb3145bc5154374171b716c21fcdcd71c89abb074219f5a01e8f26e|\
    25155c44e25b1021b9977b44fbb8bedc353410663cb36f65d403db25c4dd6e8a|\
    d95fa5cd8e8d05fa1d1c2f1c2c0c0398d07507709b93da6f1f20b3b81f55eb90|\
    6892b010d385cbfa13a81181e4b2dace82c30af6c70f1aded697d58302784331) return 0 ;;
    *) return 1 ;;
  esac
}

ui_print "- DSH Pocket 1.9.2 release13 日用看护，支持 KernelSU UAPI 5 至 7"
[ -f "$BIN" ] && [ ! -L "$BIN" ] && [ "$(hash "$BIN")" = "$EXPECT" ] || abort "! 模块内看护文件校验失败"
[ ! -L "$DIR" ] || abort "! 看护目录不能是符号链接"
umask 077
[ -d "$DIR" ] || mkdir -m 700 "$DIR" || abort "! 无法创建固定看护目录"
[ "$(stat -c %u "$DIR")" = 0 ] || abort "! 固定看护目录必须由 root 所有"
perm=$(stat -c %a "$DIR") || abort "! 无法检查固定目录"
case "$perm" in *[2367]?|*[2367]) abort "! 固定目录可被其他用户写入" ;; esac
old=
if [ -e "$TARGET" ] || [ -L "$TARGET" ]; then
  [ -f "$TARGET" ] && [ ! -L "$TARGET" ] && [ "$(stat -c '%u:%g:%a:%h' "$TARGET")" = 0:0:700:1 ] ||
    abort "! 固定看护的类型或权限异常"
  old=$(hash "$TARGET")
  # The installed module ZIP may already be newer than the fixed helper after
  # an interrupted update. Accept only known official predecessor bytes.
  [ "$old" = "$EXPECT" ] || known_predecessor "$old" ||
    abort "! 现有看护不是已知的 DSH Pocket 正式版本，保留原文件"
fi

if [ "$old" != "$EXPECT" ]; then
  NEW=$(mktemp "$DIR/.root-session.XXXXXX") || abort "! 无法创建安装临时文件"
  if ! cp "$BIN" "$NEW" || ! chown 0:0 "$NEW" || ! chmod 700 "$NEW" ||
     [ "$(hash "$NEW")" != "$EXPECT" ]; then
    rm -f "$NEW"; abort "! 新看护校验失败"
  fi
  chcon u:object_r:adb_data_file:s0 "$NEW" 2>/dev/null || ui_print "- 使用固定目录继承的文件标签"
  if [ -n "$old" ]; then
    # Recheck the accepted predecessor just before replacing its directory entry.
    if [ -L "$TARGET" ] || [ "$(hash "$TARGET")" != "$old" ] || ! mv -f "$NEW" "$TARGET"; then
      rm -f "$NEW"; abort "! 无法原子更新已知版本"
    fi
  else
    if ! ln "$NEW" "$TARGET"; then rm -f "$NEW"; abort "! 目标已变化"; fi
    rm -f "$NEW" || abort "! 无法回收安装临时文件"
  fi
fi
ui_print "- 新会话使用当前看护；现有引擎继续运行"
# Guest /tmp selection is deliberately not part of installation. The app's
# GuestTmpGeneration and the boot hook retry it without leaving a half-updated
# fixed helper behind.
