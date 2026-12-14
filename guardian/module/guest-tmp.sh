#!/system/bin/sh
# Select the on-disk temporary directory for Android BOOT_COUNT; reclaim previous generations.
module=$(cd -P "$(dirname "$0")" && pwd -P) || exit 1
. "$module/cleanup.sh" || exit 1
LOG=$LOCKDIR/boot-cleanup.log
umask 077

case "$1" in --initialize|--clean) ;; *) exit 64 ;; esac
packages=$(cmd package list packages -U --user 0 "$BASE") || exit 1
uid=$(printf '%s\n' "$packages" | awk -v p="package:$BASE" '$1==p && $2 ~ /^uid:[0-9]+$/ {sub(/^uid:/,"",$2); print $2}')
[ -n "$uid" ] || exit 0
case "$uid" in ''|*[!0-9]*) exit 1 ;; esac
[ "$uid" -ge 10000 ] && [ "$uid" -lt 100000 ] || exit 1
data=$DATA/$BASE
runtime=$data/files/runtime
[ -d "$runtime/rootfs" ] || exit 0
boot=$(/system/bin/settings get global boot_count) || exit 1
case "$boot" in ''|*[!0-9]*) echo "Android boot_count unavailable" >&2; exit 1 ;; esac
for dir in "$data" "$data/files" "$runtime" "$runtime/rootfs"; do
  [ -d "$dir" ] && [ ! -L "$dir" ] && [ "$(stat -c %u "$dir")" = "$uid" ] || exit 1
done

# The privileged shell opens the module's source as stdin. Only Android binaries run
# before verifying the child identity; the guest interpreter, loader and libraries are
# App-owned. KSU's restriction and Linux no_new_privs are both inherited by the guest.
/data/adb/ksu/bin/busybox setpriv --nnp \
  /system/bin/su --ksu-no-new-privs -g "$uid" -G "$uid" -s /system/bin/sh "$uid" -c "
  /system/bin/awk -v u=$uid '
    \$1==\"Uid:\" || \$1==\"Gid:\" {for(i=2;i<=NF;i++) if(\$i!=u) bad=1; seen++}
    \$1==\"Groups:\" {for(i=2;i<=NF;i++) if(\$i!=u) bad=1; seen++}
    \$1 ~ /^Cap(Inh|Prm|Eff|Amb):\$/ {if(\$2 !~ /^0+\$/) bad=1; seen++}
    \$1==\"NoNewPrivs:\" {if(\$2!=1) bad=1; seen++}
    END {exit(bad || seen!=8)}
  ' /proc/self/status || exit 77
  cd / || exit 1
  exec /system/bin/env -i LC_ALL=C PATH=/system/bin PYTHONHOME='$runtime/rootfs/opt/python' \
    '$runtime/rootfs/lib/ld-linux-aarch64.so.1' \
    --library-path '$runtime/rootfs/opt/python/lib:$runtime/rootfs/usr/lib/aarch64-linux-gnu' \
    '$runtime/rootfs/opt/python/bin/python3' -sSBP - '$runtime' '$boot'
" < "$module/guest-tmp.py"
