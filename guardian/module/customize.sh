#!/system/bin/sh
# A running session retains its mapped inode. Only subsequent starts open the new executable.
BIN="$MODPATH/root-session"
EXPECT="@GUARDIAN_SHA256@"
DIR=/data/adb/dsh-pocket
TARGET="$DIR/root-session"
hash() { sha256sum "$1" | cut -d' ' -f1; }

ui_print "- DSH Pocket 1.9.2 release11 日用看护，支持 KernelSU UAPI 5 至 7"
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
  # A rebuild may produce different bytes. Only adopt the previous Pocket module.
  if [ "$old" != "$EXPECT" ]; then
    installed=/data/adb/modules/dsh-pocket-guardian/root-session
    [ -n "$old" ] && [ -f "$installed" ] && [ ! -L "$installed" ] &&
      [ "$(stat -c %u "$installed")" = 0 ] && [ "$(hash "$installed")" = "$old" ] ||
      abort "! 现有看护与已安装的 DSH Pocket 模块不匹配，保留原文件"
  fi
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
# On initial adoption the current boot inherits the physical tmp directory.
rootfs=/data/user/0/io.github.kouzakiumi.dsh_pocket/files/runtime/rootfs
if [ -d "$rootfs" ] && [ "$(getprop sys.user.0.ce_available)" = true ]; then
  sh "$MODPATH/guest-tmp.sh" --initialize || abort "! 临时目录代际切换或回收未完成，请查看错误后重试"
  ui_print "- 已连接本次开机的临时目录；手机重启后回收上一代"
fi
