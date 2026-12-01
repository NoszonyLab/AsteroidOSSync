#!/bin/bash
# The app against the services of the watch behind a real sshd, in a throwaway container on this computer:
# live.sh <checkout of asteroid-watch-manager> <build directory of its watch/settings/check.sh>
# Needs its images wm-pkg-dev and wm-bridge-dev, and podman build -t desk-live -f live/Containerfile live
set -eu
here=$(cd "$(dirname "$0")" && pwd)
top=$(realpath "$1")
settings=$(realpath "$2")
engine=${ENGINE:-podman}
c=$($engine run -d --rm --memory 6g --security-opt label=disable -v "$top:$top:ro" -v "$here:$here:ro" -v "$settings:$settings:ro" -p 127.0.0.1::2222 \
    --cap-add SYS_ADMIN,NET_ADMIN,SYS_PTRACE,AUDIT_WRITE --systemd=always localhost/desk-live /lib/systemd/systemd)
trap '$engine kill "$c" >/dev/null' EXIT
$engine exec "$c" sh -c 'until systemctl is-system-running 2>/dev/null | grep -qE "running|degraded"; do sleep 0.2; done'
$engine exec "$c" python3 -B "$here/watch.py" "$top/watch" "$settings"
DESK_LIVE_PORT=$($engine port "$c" 2222 | cut -d: -f2)
export DESK_LIVE_PORT DESK_LIVE_EXEC="$engine exec -i $c"
cd "$here/../.." && ${GRADLEW:-./gradlew} :desktop:test --tests '*LiveTest*' --rerun
