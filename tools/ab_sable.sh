#!/usr/bin/env bash
# A/B one of Tessellate's Sable compat patches under tools/bench_sable.py's block-change load.
#
# The "without" arm starts the server with -Dtessellate.patches.disable=<patch>. Arms run in ABBA
# order, each on a freshly generated world so nothing from the previous arm is still ticking.
#
# Needs Sable's NeoForge jar in run/mods, RCON in run/server.properties and
# TESSELLATE_RCON_PASSWORD. Optional:
#   PYTHON=<exe>     interpreter to use
#   PROFILE=1        record 20 s of JFR per arm and print the most contended monitors
#                    (needs jcmd and jfr: from JAVA_HOME if set, else from PATH)
#   THROTTLING=off   disable adaptive throttling to measure raw throughput; by default area TPS
#                    reflects what players get. The config is restored afterwards.
# JAVA_TOOL_OPTIONS is passed through to both arms; the "without" arm appends its flag to it.
#
# Usage: bash tools/ab_sable.sh <patch-id> [grid] [rounds]
#   e.g. bash tools/ab_sable.sh sable.common-events.batch-physics-updates 64 2
# Rounds must be even, so each arm runs first as often as second. 1 runs a single unbalanced pair
# for a quick check.

set -u
cd "$(dirname "$0")/.." || exit 1

PATCH="${1:?usage: ab_sable.sh <patch-id> [grid] [rounds]}"
GRID="${2:-64}"
ROUNDS="${3:-2}"
for value in "$GRID" "$ROUNDS"; do
    case "$value" in
        '' | *[!0-9]*) echo "ab_sable: grid and rounds must be positive integers, got '$value'" >&2
                       exit 2 ;;
    esac
done
GRID=$((10#$GRID))
ROUNDS=$((10#$ROUNDS))
if [ "$GRID" -lt 1 ] || [ "$ROUNDS" -lt 1 ]; then
    echo "ab_sable: grid and rounds must be at least 1" >&2
    exit 2
fi
if [ "$ROUNDS" -gt 1 ] && [ $((ROUNDS % 2)) -ne 0 ]; then
    echo "ab_sable: rounds must be even (ABBA) or 1, got $ROUNDS" >&2
    exit 2
fi
if [ "$ROUNDS" -eq 1 ]; then
    echo "ab_sable: warning: 1 round runs \"without\" before \"with\" only once, so the order" \
         "can bias the result; use an even number of rounds to compare" >&2
fi

OUT="${TMPDIR:-/tmp}/tessellate-ab-sable"
SAVE="$OUT/results.json"
mkdir -p "$OUT"
rm -f "$SAVE"

: "${TESSELLATE_RCON_PASSWORD:?set TESSELLATE_RCON_PASSWORD}"
export PYTHONUNBUFFERED=1

# The developer's local JDK, used only when JAVA_HOME is unset and it exists; otherwise Gradle and
# the JDK tools come from PATH.
LOCAL_JDK="/c/Program Files/Eclipse Adoptium/jdk-21.0.12.101-hotspot"
if [ -z "${JAVA_HOME:-}" ] && [ -d "$LOCAL_JDK/bin" ]; then
    export JAVA_HOME="$LOCAL_JDK"
fi

jdk_tool() {  # name
    if [ -n "${JAVA_HOME:-}" ]; then
        command -v "${JAVA_HOME%[/\\]}/bin/$1"
    else
        command -v "$1"
    fi
}

PYTHON="${PYTHON:-python}"
# On Windows "python" can be the Store stub; fail now rather than after booting a server.
"$PYTHON" -c "import sys" 2>/dev/null || { echo "ab_sable: $PYTHON does not run; set PYTHON" >&2; exit 1; }

if [ "${PROFILE:-0}" = 1 ]; then
    if ! JCMD=$(jdk_tool jcmd) || ! JFR=$(jdk_tool jfr); then
        echo "ab_sable: PROFILE=1 needs jcmd and jfr; set JAVA_HOME to a JDK" >&2
        exit 1
    fi
fi

# The user's JAVA_TOOL_OPTIONS, restored around each server start.
if [ -n "${JAVA_TOOL_OPTIONS+set}" ]; then USER_TOOL_OPTIONS_SET=1; else USER_TOOL_OPTIONS_SET=0; fi
USER_TOOL_OPTIONS="${JAVA_TOOL_OPTIONS:-}"

restore_tool_options() {
    if [ "$USER_TOOL_OPTIONS_SET" = 1 ]; then
        export JAVA_TOOL_OPTIONS="$USER_TOOL_OPTIONS"
    else
        unset JAVA_TOOL_OPTIONS
    fi
}

CONFIG="run/config/tessellate-common.toml"
BACKUP="$OUT/tessellate-common.toml.bak"
RESTORE_CONFIG=0
if [ -e "$BACKUP" ]; then
    # Left by a run that was killed before its cleanup, so $CONFIG may still have
    # adaptiveThrottling = false and the backup may be the only copy of the original.
    echo "ab_sable: $BACKUP is left from an interrupted run, and $CONFIG may still have" \
         "adaptiveThrottling = false. Check $CONFIG, then move the backup over it or delete" \
         "the backup, and retry" >&2
    exit 1
fi
if [ "${THROTTLING:-on}" = off ]; then
    # The config only exists after the server's first start; without it the arms would
    # silently run throttled.
    if ! grep -qE '^\s*adaptiveThrottling = ' "$CONFIG" 2>/dev/null; then
        echo "ab_sable: adaptiveThrottling not found in $CONFIG; start the server once first" >&2
        exit 1
    fi
fi

cleanup() {
    bash tools/kill_server.sh >/dev/null 2>&1
    # Only a backup this run made: an older one may hold an already modified config.
    if [ "$RESTORE_CONFIG" = 1 ] && mv "$BACKUP" "$CONFIG"; then
        RESTORE_CONFIG=0
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if [ "${THROTTLING:-on}" = off ]; then
    cp "$CONFIG" "$BACKUP" || exit 1
    RESTORE_CONFIG=1
    sed -i -E 's/^(\s*)adaptiveThrottling = .*/\1adaptiveThrottling = false/' "$CONFIG"
fi

start_server() {  # log
    bash tools/kill_server.sh >/dev/null 2>&1
    rm -rf run/world
    ./gradlew :neoforge:runServer > "$1" 2>&1 &
    local pid=$!
    for _ in $(seq 1 200); do
        grep -qE 'Done \([0-9.]+s\)' "$1" 2>/dev/null && return 0
        kill -0 "$pid" 2>/dev/null || { echo "server exited; see $1" >&2; return 1; }
        sleep 3
    done
    echo "server never became ready" >&2
    return 1
}

# tools/rcon.py's port. Only the dedicated server listens on it, so this finds the server's JVM
# whatever its command line, and never a client that happens to be open.
RCON_PORT=25585

server_pid() {
    local pid=""
    if command -v powershell.exe >/dev/null 2>&1; then
        pid=$(powershell.exe -NoProfile -Command "(Get-NetTCPConnection -LocalPort $RCON_PORT \
            -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1).OwningProcess" \
            2>/dev/null | tr -d '\r')
    elif command -v lsof >/dev/null 2>&1; then
        pid=$(lsof -t -iTCP:"$RCON_PORT" -sTCP:LISTEN 2>/dev/null | head -n 1)
    fi
    case "$pid" in
        '' | *[!0-9]*) return 1 ;;
    esac
    echo "$pid"
}

run_arm() {  # label round
    local label="$1" log="$OUT/$1-$2.log"
    echo
    echo "================ round $2, arm: $label ================"
    if [ "$label" = without ]; then
        local disable="-Dtessellate.patches.disable=$PATCH"
        export JAVA_TOOL_OPTIONS="${USER_TOOL_OPTIONS:+$USER_TOOL_OPTIONS }$disable"
    else
        restore_tool_options
    fi
    start_server "$OUT/server-$label-$2.log" || { restore_tool_options; return 1; }
    restore_tool_options

    local hold=0
    [ "${PROFILE:-0}" = 1 ] && hold=25
    (cd tools && "$PYTHON" bench_sable.py --grid "$GRID" --hold "$hold" --keep \
        --save "$SAVE" --label "$label") > "$log" 2>&1 &
    local bench=$!
    local jfr="$OUT/$label-$2.jfr" profile_error=""
    if [ "$hold" != 0 ]; then
        while kill -0 "$bench" 2>/dev/null && ! grep -q "holding the load" "$log"; do sleep 1; done
        local pid
        if ! grep -q "holding the load" "$log"; then
            profile_error="the benchmark ended before its hold"
        elif ! pid=$(server_pid); then
            profile_error="nothing is listening on RCON port $RCON_PORT"
        elif ! "$JCMD" "$pid" JFR.start duration=20s filename="$jfr" settings=profile \
                "jdk.JavaMonitorEnter#threshold=1ms" >/dev/null; then
            profile_error="jcmd could not start JFR in pid $pid"
        fi
    fi
    local status=0
    wait "$bench" || status=$?
    grep -E "sample:|mean area|main MSPT|FAIL|\[PASS\] every Sable" "$log"
    if [ "$hold" != 0 ] && [ -z "$profile_error" ]; then
        sleep 2
        "$JFR" view --width 160 contention-by-site "$jfr" | head -n 8
    fi
    if [ "$status" != 0 ]; then
        echo "ab_sable: the benchmark failed in arm $label (exit $status); see $log" >&2
        return 1
    fi
    if [ -n "$profile_error" ]; then
        echo "ab_sable: no profile for arm $label: $profile_error" >&2
        return 1
    fi
}

for round in $(seq 1 "$ROUNDS"); do
    if [ $((round % 2)) = 1 ]; then order="without with"; else order="with without"; fi
    for arm in $order; do
        run_arm "$arm" "$round" || exit 1
    done
done

echo
echo "================ collected ($PATCH, grid $GRID) ================"
(cd tools && "$PYTHON" bench_sable.py --report "$SAVE")
