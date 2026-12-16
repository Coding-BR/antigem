#!/system/bin/sh
# AntiGem adapter for externally managed Droidspaces containers.
set -u
DS=/data/local/Droidspaces/bin/droidspaces
BASE=/data/local/Droidspaces/Containers
[ -x "$DS" ] || { echo "Droidspaces executable not found: $DS" >&2; exit 1; }
die() { echo "$*" >&2; exit 1; }
valid_name() { case "$1" in ''|.|..|*[!A-Za-z0-9._-]*) return 1;; esac; [ "${#1}" -le 40 ]; }
valid_user() { case "$1" in ''|*[!A-Za-z0-9_-]*|[-0-9]*) return 1;; esac; [ "${#1}" -le 32 ]; }
valid_b64() { case "$1" in *[!A-Za-z0-9+/=]*) return 1;; esac; }
op=${1:-}; shift || :
root= user= cmd= cwd= term=xterm-256color bridge= target= port= share=0 asroot=0 interactive=0
while [ "$#" -gt 0 ]; do
  case "$1" in
    --as-root) asroot=1; shift;;
    --share) share=1; shift;;
    --interactive) interactive=1; shift;;
    --root|--user|--cmd|--cwd|--term|--bridge|--dns|--tz|--path|--port)
      key=$1; [ "$#" -ge 2 ] || die "missing value for $key"; val=$2; shift 2
      case "$key" in
        --root) root=$val;; --user) user=$val;; --cmd) cmd=$val;;
        --cwd) cwd=$val;; --term) term=$val;; --bridge) bridge=$val;; --path) target=$val;; --port) port=$val;;
      esac;;
    *) die "unknown argument: $1";;
  esac
done
if [ "$op" = droidspaces-discover ]; then
  [ -d "$BASE" ] || die "Droidspaces container directory not found"
  for d in "$BASE"/*; do
    [ -f "$d/container.config" ] || continue
    n=${d##*/}; valid_name "$n" || continue
    mode=
    while IFS='=' read -r k v; do [ "$k" = net_mode ] && mode=$v; done < "$d/container.config"
    printf 'CONFIG|%s|%s\n' "$n" "$mode"
  done
  data=$("$DS" show --json) || die "Cannot list Droidspaces containers"
  printf 'RUNNING=%s\n' "$data"
  exit 0
fi
case "$root" in droidspaces:*) name=${root#droidspaces:};; *) die "invalid container";; esac
valid_name "$name" || die "invalid container name"
[ -f "$BASE/$name/container.config" ] || die "container is not registered"
[ -z "$user" ] || valid_user "$user" || die "invalid user"
valid_b64 "$cmd" && valid_b64 "$cwd" || die "invalid base64"
ds() { "$DS" --name="$name" "$@"; }
user_run() {
  [ -n "$user" ] || die "container user is required"
  "$DS" --name="$name" --user="$user" run -- "$@"
}
info() { ds info --json; }
bridge_pid() {
  user_run /bin/sh -c '
    f="$HOME/.local/state/antigem-droidspaces/bridge.pid"
    p=$(cat "$f" 2>/dev/null) || exit 1
    case "$p" in ""|*[!0-9]*) exit 1;; esac
    exe=$(readlink "/proc/$p/exe" 2>/dev/null) || exit 1
    case "$exe" in /opt/antigem/droidspaces/agy_ide_bridge|"/opt/antigem/droidspaces/agy_ide_bridge (deleted)") ;; *) exit 1;; esac
    kill -0 "$p" 2>/dev/null || exit 1
    echo "$p"
  '
}
bridge_stop() {
  user_run /bin/sh -c '
    d="$HOME/.local/state/antigem-droidspaces"
    p=$(cat "$d/bridge.pid" 2>/dev/null) || exit 0
    case "$p" in ""|*[!0-9]*) exit 1;; esac
    exe=$(readlink "/proc/$p/exe" 2>/dev/null) || exe=
    case "$exe" in
      /opt/antigem/droidspaces/agy_ide_bridge|"/opt/antigem/droidspaces/agy_ide_bridge (deleted)") kill "$p" 2>/dev/null || :;;
    esac
    rm -f "$d/bridge.pid"
  '
}
case "$op" in
  droidspaces-default-user)
    ds run -- /bin/sh -c '
      while IFS=: read -r n x uid rest; do
        case "$uid" in ""|*[!0-9]*) continue;; esac
        if [ "$uid" -ge 1000 ] && [ "$uid" -lt 60000 ]; then echo "$n"; exit 0; fi
      done < /etc/passwd
      echo root
    ';;
  droidspaces-check-terminal-user) user_run id -u;;
  droidspaces-check-user)
    info >/dev/null || die "Container is not running"
    user_run id -u;;
  droidspaces-info) info;;
  droidspaces-routes) user_run /bin/sh -c 'cat /proc/net/route';;
  droidspaces-start) ds start;;
  droidspaces-connect)
    case "$port" in ''|*[!0-9]*) die "Invalid port";; esac
    [ "$port" -ge 1024 ] && [ "$port" -le 65535 ] || die "Invalid port"
    [ -n "$user" ] || die "Container user is required"
    exec "$DS" --name="$name" --user="$user" --stdin run -- /bin/bash -c '
      exec 3<>"/dev/tcp/127.0.0.1/$1" || exit 1
      cat <&3 & reader=$!
      cat <&0 >&3 & writer=$!
      trap "kill $reader $writer 2>/dev/null || :" EXIT
      trap "exit 1" HUP INT TERM
      wait -n "$reader" "$writer" || :
      # A client may close its write side after sending a request.
      # Keep reading the response until the container closes the socket.
      if kill -0 "$reader" 2>/dev/null; then
        wait "$reader" || :
      fi
    ' sh "$port";;
  droidspaces-start-host)
    info >/dev/null 2>&1 && die "Container is already running; stop it in Droidspaces first"
    if [ "$share" = 1 ]; then
      base=${0%/chroot/*}
      [ "$target" = "$base" ] || die "Invalid app files directory"
      x="$base/x11/tmp/.X11-unix"
      [ -d "$x" ] && [ ! -L "$x" ] || die "Shared directory is not ready"
      # Do not add a second source for a destination already configured by the user.
      binds=
      while IFS='=' read -r key value; do [ "$key" = bind_mounts ] && binds=$value; done < "$BASE/$name/container.config"
      oldifs=$IFS; IFS=,; set -- $binds; IFS=$oldifs
      for spec in "$@"; do
        src=${spec%%:*}; rest=${spec#*:}; dst=${rest%%:*}
        case "$dst" in
          /tmp/.X11-unix) [ "$src" = "$x" ] || die "X11 destination already has a different bind";;
        esac
      done
      ds --net=host --bind="$x:/tmp/.X11-unix" start
    else
      ds --net=host start
    fi;;
  start)
    info >/dev/null || die "Container is stopped. Start it in Droidspaces."
    if [ -n "$bridge" ]; then
      [ -f "$bridge" ] || die "Linux bridge file not found"
      sum=$(sha256sum "$bridge") || die "Cannot hash bridge"
      sum=${sum%% *}
      cat "$bridge" | "$DS" --name="$name" --stdin run -- /bin/sh -c '
        set -e
        d=/opt/antigem/droidspaces
        mkdir -p "$d"
        tmp=$(mktemp "$d/.bridge.XXXXXX")
        trap '\''rm -f "$tmp"'\'' EXIT
        cat > "$tmp"
        actual=$(sha256sum "$tmp"); actual=${actual%% *}
        [ "$actual" = "$1" ] || { echo "Bridge checksum mismatch" >&2; exit 1; }
        chmod 755 "$tmp"
        if cmp -s "$tmp" "$d/agy_ide_bridge"; then echo bridge=current
        else mv -f "$tmp" "$d/agy_ide_bridge"; echo bridge=updated; fi
      ' sh "$sum" || die "Cannot install Linux bridge in container"
    fi
    bp=$(bridge_pid 2>/dev/null) && echo "bridge_pid=$bp"
    echo started;;
  status)
    data=$(info 2>/dev/null) || { echo ns_mode=private; echo procs=0; exit 0; }
    pid=$(printf '%s' "$data" | sed -n 's/.*"pid":\([0-9][0-9]*\).*/\1/p')
    [ -n "$pid" ] && echo "holder=$pid"
    echo ns_mode=private
    bp=$(bridge_pid 2>/dev/null) && echo "bridge=$bp"
    echo procs=0;;
  exec)
    if [ "$interactive" = 1 ] && [ -z "$cmd" ] && [ -z "$cwd" ]; then
      [ "$asroot" = 1 ] && user=root
      [ -n "$user" ] || die "container user is required"
      exec "$DS" --name="$name" enter "$user"
    fi
    if [ "$asroot" = 1 ]; then
      set -- "$DS" --name="$name" --stdin run --
    else
      [ -n "$user" ] || die "container user is required"
      set -- "$DS" --name="$name" --user="$user" --stdin run --
    fi
    if [ "$interactive" = 1 ]; then
      # Droidspaces run forwards pipes. Allocate a PTY for shells with a cwd or command.
      exec "$@" /bin/sh -c '
        command -v script >/dev/null || { echo "Install util-linux for interactive terminals" >&2; exit 1; }
        export ANTIGEM_TERM_CWD="$1" ANTIGEM_TERM_CMD="$2" TERM="$3" COLORTERM=truecolor
        exec script -q -c '\''          if [ -n "$ANTIGEM_TERM_CWD" ]; then
            dir=$(printf "%s" "$ANTIGEM_TERM_CWD" | base64 -d) || exit 1
            cd -- "$dir" || exit 1
          fi
          if [ -n "$ANTIGEM_TERM_CMD" ]; then
            command=$(printf "%s" "$ANTIGEM_TERM_CMD" | base64 -d) || exit 1
            exec /bin/bash -lc "$command"
          fi
          exec /bin/bash -l
        '\'' /dev/null
      ' sh "$cwd" "$cmd" "$term"
    fi
    exec "$@" /bin/sh -c '
      export TERM="$1" COLORTERM=truecolor
      if [ -n "$2" ]; then
        dir=$(printf "%s" "$2" | base64 -d) || exit 1
        cd -- "$dir" || exit 1
      fi
      if [ -n "$3" ]; then
        script=$(printf "%s" "$3" | base64 -d) || exit 1
        exec /bin/bash -lc "$script"
      fi
      exec /bin/bash -l
    ' sh "$term" "$cwd" "$cmd";;
  x11-bind)
    base=${0%/chroot/*}
    [ "$target" = "$base/x11/tmp/.X11-unix" ] || die "Invalid X11 socket directory"
    host=$(stat -c '%d:%i' "$target" 2>/dev/null) || die "X11 socket directory missing"
    guest=$(ds run -- stat -c '%d:%i' /tmp/.X11-unix 2>/dev/null) || guest=
    [ "$host" = "$guest" ] || die "Restart the container with AntiGem folder sharing enabled"
    echo x11=bound;;
  bridge-start)
    [ -n "$cmd" ] || die "missing bridge command"
    bridge_stop || die "Cannot stop previous bridge"
    user_run /bin/sh -c '
      set -e
      command -v setsid >/dev/null
      d="$HOME/.local/state/antigem-droidspaces"
      umask 077; mkdir -p "$d"
      command=$(printf "%s" "$1" | base64 -d)
      export ANTIGEM_CHROOT=1
      nohup setsid /bin/bash -lc "exec $command" </dev/null >"$d/bridge.log" 2>&1 &
      echo "$!" > "$d/bridge.pid"
    ' sh "$cmd" || die "Cannot start bridge"
    i=0
    while [ "$i" -lt 30 ]; do
      bp=$(bridge_pid 2>/dev/null) && { echo "bridge=$bp"; exit 0; }
      sleep 0.1; i=$((i+1))
    done
    die "Bridge did not start; inspect the container's ~/.local/state/antigem-droidspaces/bridge.log";;
  bridge-stop|stop) bridge_stop;;
  bridge-log) user_run /bin/sh -c 'exec tail -n 400 -f "$HOME/.local/state/antigem-droidspaces/bridge.log"';;
  dns) echo dns=managed_by_droidspaces;;
  *) die "Operation $op is managed by Droidspaces";;
esac
