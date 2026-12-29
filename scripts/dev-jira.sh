#!/usr/bin/env bash
# Run a local Jira Software 10.3.26 with the current Next Stop build installed.
#
#   scripts/dev-jira.sh start    build the plugin and start Jira
#   scripts/dev-jira.sh stop     stop Jira cleanly
#   scripts/dev-jira.sh status   show whether Jira is running
#   scripts/dev-jira.sh test     run the integration tests against the running Jira
#   scripts/dev-jira.sh logs     follow the Jira log
#
# Jira runs at http://localhost:2991/jira (admin / admin), so it can run next to another
# development Jira on the usual port 2990. Its data lives in target/ and is lost by `mvn clean`.
#
# Needs a JDK 17 (JAVA_HOME, or ~/tools/jdk-17*) and Maven 3.8+ (PATH, or ~/tools/apache-maven-*).
set -euo pipefail

ROOT=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)
PORT=2991
AJP_PORT=8010
URL=http://localhost:$PORT/jira
STATE_DIR=${XDG_STATE_HOME:-$HOME/.local/state}/next-stop
LOG=$STATE_DIR/jira.log
PID_FILE=$STATE_DIR/jira.pid
START_TIMEOUT=${START_TIMEOUT:-1800}

die() { printf 'ERROR: %s\n' "$*" >&2; exit 1; }

find_tools() {
    local c
    for c in "${JAVA_HOME:-}" "$HOME"/tools/jdk-17* /usr/lib/jvm/*17*; do
        [ -x "$c/bin/javac" ] && "$c/bin/java" -version 2>&1 | grep -q 'version "17\.' || continue
        export JAVA_HOME=$c
        break
    done
    [ -n "${JAVA_HOME:-}" ] && "$JAVA_HOME/bin/java" -version 2>&1 | grep -q 'version "17\.' \
        || die "JDK 17 not found. Set JAVA_HOME to one."
    MVN=$(command -v mvn || ls -d "$HOME"/tools/apache-maven-*/bin/mvn 2>/dev/null | tail -n 1)
    [ -n "$MVN" ] || die "Maven not found."
}

jira_up() { curl -fsS -m 10 "$URL/status" 2>/dev/null | grep -q '"RUNNING"'; }

group() {
    local pgid
    pgid=$(cat "$PID_FILE" 2>/dev/null) && [ -n "$pgid" ] && kill -0 -- "-$pgid" 2>/dev/null && echo "$pgid"
}

failed() {
    grep -m 5 'ERROR' "$LOG" || tail -n 30 "$LOG"
    if grep -q 'jta:jar:1.0.1B' "$LOG"; then
        echo "The JAR javax.transaction:jta:1.0.1B is no longer in the public Maven repositories."
        echo "Copy it from an existing Jira 9 installation (lib/jta-1.0.1B.jar) and install it with"
        echo "mvn install:install-file. See the README."
    fi
    die "$1 Full log: $LOG"
}

# Jira's test data says port 2990. Dashboards use this address for their requests, so it must be right.
set_base_url() {
    curl -fsS -m 30 -o /dev/null -u admin:admin -X PUT -H 'Content-Type: application/json' \
        --data "$URL" "$URL/rest/api/2/settings/baseUrl" \
        || echo "WARNING: could not set Jira's base URL to $URL. Dashboards will not work until you do." >&2
}

start() {
    jira_up && { set_base_url; echo "Jira is already running at $URL"; return; }
    if ! group >/dev/null; then
        (exec 3<>"/dev/tcp/127.0.0.1/$PORT") 2>/dev/null && die "Port $PORT is used by another program."
        find_tools
        mkdir -p "$STATE_DIR"
        cd "$ROOT"
        # jira:run stops Jira when its standard input closes, so give it one that never does.
        # setsid gives Maven and Jira their own process group, so `stop` finds them all.
        setsid bash -c 'tail -f /dev/null | exec "$@"' _ "$MVN" -B -ntp -gs scripts/maven-settings.xml \
            jira:run -DskipTests -Dhttp.port=$PORT -Dajp.port=$AJP_PORT \
            -Dproduct.start.timeout=$((START_TIMEOUT * 1000)) > "$LOG" 2>&1 < /dev/null &
        echo $! > "$PID_FILE"
        # setsid needs a moment to create the process group.
        for _ in $(seq 1 50); do group >/dev/null && break; sleep 0.1; done
    fi
    echo "Waiting for Jira (log: $LOG) ..."
    local begin=$SECONDS
    until jira_up; do
        group >/dev/null || failed "Jira stopped while starting."
        [ $((SECONDS - begin)) -lt "$START_TIMEOUT" ] || failed "Jira did not start in ${START_TIMEOUT}s."
        sleep 5
    done
    set_base_url
    echo "Jira is running at $URL (admin / admin). Next Stop: $URL/plugins/servlet/next-stop"
}

stop() {
    local pgid
    pgid=$(group) || { rm -f "$PID_FILE"; echo "Jira is not running."; return; }
    echo "Stopping Jira ..."
    # Closing jira:run's input lets Maven shut Jira down cleanly, which protects its database.
    pkill -g "$pgid" -x tail || true
    for _ in $(seq 1 90); do group >/dev/null || break; sleep 2; done
    if group >/dev/null; then
        kill -TERM -- "-$pgid" || true
        sleep 15
        kill -KILL -- "-$pgid" 2>/dev/null || true
    fi
    rm -f "$PID_FILE"
    echo "Jira stopped."
}

case "${1:-}" in
    start)  start ;;
    stop)   stop ;;
    status) if jira_up; then echo "Jira is running at $URL"
            elif group >/dev/null; then echo "Jira is starting (log: $LOG)"
            else echo "Jira is not running."; fi ;;
    test)   jira_up || die "Jira is not running. Use: $0 start"
            python3 "$ROOT/scripts/integration_test.py" --url "$URL" ;;
    logs)   exec tail -n 100 -f "$LOG" ;;
    *)      sed -n '2,13p' "$0" | sed 's/^# \{0,1\}//'; exit 2 ;;
esac
