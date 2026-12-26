# Input is a generated prelude assigning TAG, ACTION, START, WINDOWS, CWD and "$@".
# Keep the 2.3.x remote bootstrap files compatible with other clients.
umask 077
D="$HOME/.dsh-app-remote"
report() { printf '%s %s\n' "$TAG" "$1"; }
fail() { report "$1"; exit 1; }
[ -n "$HOME" ] || fail start
if [ "$WINDOWS" = yes ]; then
  report "home $(cygpath -m "$HOME" 2>/dev/null || printf '%s' "$HOME")"
else
  report "home $HOME"
fi
stamp() {
  if [ -r "/proc/$1/stat" ]; then
    S=$(cat "/proc/$1/stat" 2>/dev/null) || return 1
    S=${S##*) }
    set -- $S
    [ "$#" -ge 20 ] || return 1
    shift 19
    printf '%s\n' "$1"
  else
    ps -p "$1" -o lstart= 2>/dev/null
  fi
}
ours() {
  case "$1" in ''|*[!0-9]*) return 1;; esac
  [ "$1" -gt 1 ] && kill -0 "$1" 2>/dev/null || return 1
  A=$(stamp "$1") || return 1
  B=$(cat "$D/web.st" 2>/dev/null) || return 1
  [ -n "$A" ] && [ "$A" = "$B" ]
}
read_url() {
  grep -E 'https?://[^ ]*[?&]token=' "$D/web.log" 2>/dev/null | tail -n 1
}
[ ! -L "$D" ] || fail start
P=$(cat "$D/web.pid" 2>/dev/null)
if ours "$P"; then
  if [ "$ACTION" = restart ]; then
    # Only a confirmed restart may signal the specific tracked instance.
    kill -TERM "$P" 2>/dev/null || fail shared
    i=0
    while ours "$P" && [ "$i" -lt 10 ]; do sleep 1; i=$((i+1)); done
    if ours "$P"; then fail shared; fi
  else
    [ "$(cat "$D/web.cmd" 2>/dev/null)" = "$START" ] || fail shared
    L=$(read_url)
    [ -n "$L" ] || fail shared
    report "reuse $L"
    exit 0
  fi
elif [ -n "$P" ] && [ ! -s "$D/web.st" ]; then
  # The owner cannot be established. Do not overwrite a legacy live instance.
  case "$P" in *[!0-9]*) fail shared;; esac
  if kill -0 "$P" 2>/dev/null; then fail shared; fi
fi
[ "$ACTION" != resume ] || fail stopped
mkdir -p "$D" && chmod 700 "$D" || fail start
if [ "$1" = dsh ] && ! command -v dsh >/dev/null 2>&1; then
  F=""
  for c in "$HOME/.local/bin" "$HOME/.npm-global/bin" "$HOME/.npm/bin" "$HOME/.volta/bin" "$HOME/.bun/bin" \
           "$HOME/.local/share/pnpm" "$HOME/Library/pnpm" /usr/local/bin /opt/homebrew/bin \
           "$HOME"/.nvm/versions/node/*/bin "$HOME"/.local/share/fnm/node-versions/*/installation/bin; do
    if [ -x "$c/dsh" ]; then F="$c"; fi
  done
  if [ -n "$F" ]; then PATH="$F:$PATH"; export PATH; fi
fi
if [ -n "$CWD" ]; then cd "$CWD" 2>/dev/null || fail start; fi
command -v "$1" >/dev/null 2>&1 || fail nodsh
# Competing launches never replace one another's process records or token.
mkdir "$D/starting" 2>/dev/null || fail shared
trap 'rmdir "$D/starting" 2>/dev/null' EXIT
trap 'exit 1' HUP INT TERM
P=$(cat "$D/web.pid" 2>/dev/null)
if ours "$P"; then fail shared; fi
for f in web.cmd web.log web.pid web.st; do [ ! -L "$D/$f" ] || fail start; done
printf '%s' "$START" > "$D/web.cmd" || fail start
: > "$D/web.log" || fail start
chmod 600 "$D/web.log" || fail start
NO_COLOR=1; export NO_COLOR
N=""; if command -v nohup >/dev/null 2>&1; then N=nohup; fi
$N "$@" --host 127.0.0.1 --port 0 --no-open </dev/null >>"$D/web.log" 2>&1 &
P=$!
stamp "$P" > "$D/web.st"
printf '%s\n' "$P" > "$D/web.pid" || fail start
i=0
while [ "$i" -lt 60 ]; do
  L=$(read_url)
  if [ -n "$L" ]; then
    if [ "$WINDOWS" = yes ]; then stamp "$P" > "$D/web.st"; fi
    trap - EXIT
    rmdir "$D/starting" 2>/dev/null
    report "started $L"
    exit 0
  fi
  if ! kill -0 "$P" 2>/dev/null; then fail exited; fi
  sleep 1; i=$((i+1))
done
fail timeout
