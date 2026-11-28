#!/usr/bin/env bash
#
# Starts, stops and inspects Order Desk.
#
#   ./orderdesk.sh start | stop | restart | status | logs [-f] [lines]
#
# Optional environment variables:
#   ORDERDESK_PORT       port to listen on (default 8585)
#   ORDERDESK_DATA_DIR   database, settings, recordings and logs (default ~/.orderdesk)
#   ORDERDESK_LAN        1 opens the server to the shop's network, so the kitchen display and counter screens can
#                        reach it. Without it, only this machine can.
#   JAVA_OPTS            extra JVM options

set -u

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
JAR="$ROOT/target/orderdesk.jar"
PORT="${ORDERDESK_PORT:-8585}"
DATA_DIR="${ORDERDESK_DATA_DIR:-$HOME/.orderdesk}"
LAN="${ORDERDESK_LAN:-0}"
PID_FILE="$DATA_DIR/orderdesk.pid"
LOG_FILE="$DATA_DIR/logs/orderdesk.log"
STATUS_URL="http://127.0.0.1:$PORT/api/status"
START_TIMEOUT=60
STOP_TIMEOUT=30
MAX_LOG_BYTES=$((10 * 1024 * 1024))

# Prints the PID only if the recorded process really is this app, since the OS can reuse a stale PID.
running_pid() {
  [ -f "$PID_FILE" ] || return 1
  local pid
  pid="$(cat "$PID_FILE" 2>/dev/null)"
  [ -n "$pid" ] || return 1
  case "$(ps -o command= -p "$pid" 2>/dev/null)" in
    *orderdesk.jar*) echo "$pid" ;;
    *) return 1 ;;
  esac
}

# This machine's addresses on the shop network (IPv4), one per line.
lan_addresses() {
  if command -v ipconfig >/dev/null 2>&1 && [ "$(uname)" = "Darwin" ]; then
    for i in en0 en1 en2 en3 en4 en5; do ipconfig getifaddr "$i" 2>/dev/null; done
  else
    hostname -I 2>/dev/null | tr ' ' '\n' | grep -E '^[0-9]+\.' || true
  fi
}

start() {
  local pid
  if pid="$(running_pid)"; then
    echo "Order Desk is already running (PID $pid) at http://localhost:$PORT"
    return 0
  fi
  if [ ! -f "$JAR" ]; then
    echo "Can't find $JAR. Build it first: (cd frontend && npx ng build) && mvn -q package" >&2
    return 1
  fi
  if ! command -v java >/dev/null 2>&1; then
    echo "Can't find java. Order Desk needs Java 17 or newer." >&2
    return 1
  fi
  if command -v lsof >/dev/null 2>&1 && lsof -nP -iTCP:"$PORT" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "Port $PORT is already in use. Stop that program, or choose another port: ORDERDESK_PORT=9000 $0 start" >&2
    return 1
  fi

  mkdir -p "$(dirname "$LOG_FILE")"
  if [ -f "$LOG_FILE" ] && [ "$(wc -c <"$LOG_FILE")" -gt "$MAX_LOG_BYTES" ]; then
    mv "$LOG_FILE" "$LOG_FILE.1"
  fi

  local address=127.0.0.1 hosts="localhost,127.0.0.1,[::1]" lan_urls=""
  if [ "$LAN" = "1" ]; then
    address=0.0.0.0
    local name ip
    name="$(hostname -s 2>/dev/null || hostname)"
    hosts="$hosts,$name,$name.local"
    for ip in $(lan_addresses); do
      hosts="$hosts,$ip"
      lan_urls="$lan_urls http://$ip:$PORT"
    done
  fi

  # shellcheck disable=SC2086  # JAVA_OPTS is meant to split into separate options.
  nohup java ${JAVA_OPTS:-} -jar "$JAR" --server.port="$PORT" --server.address="$address" \
    --orderdesk.data-dir="$DATA_DIR" --orderdesk.allowed-hosts="$hosts" >>"$LOG_FILE" 2>&1 &
  pid=$!
  echo "$pid" >"$PID_FILE"

  printf 'Starting Order Desk'
  local waited=0
  while [ "$waited" -lt "$START_TIMEOUT" ]; do
    if ! kill -0 "$pid" 2>/dev/null; then
      echo
      rm -f "$PID_FILE"
      echo "Order Desk exited during startup. Last log lines:" >&2
      tail -n 20 "$LOG_FILE" >&2
      return 1
    fi
    if curl -fsS -m 2 "$STATUS_URL" >/dev/null 2>&1; then
      echo
      echo "Order Desk is running (PID $pid) at http://localhost:$PORT"
      if [ -n "$lan_urls" ]; then
        echo "Screens on the shop network can use:$lan_urls"
      fi
      if curl -fsS -m 2 "$STATUS_URL" 2>/dev/null | grep -q '"setupRequired":true'; then
        echo "First run: open http://localhost:$PORT on this machine to set up the shop."
      fi
      return 0
    fi
    printf '.'
    sleep 1
    waited=$((waited + 1))
  done
  echo
  echo "Order Desk hasn't answered after ${START_TIMEOUT}s but is still running (PID $pid). Check: $0 logs" >&2
  return 1
}

stop() {
  local pid
  if ! pid="$(running_pid)"; then
    rm -f "$PID_FILE"
    echo "Order Desk is not running"
    return 0
  fi
  kill "$pid"
  printf 'Stopping Order Desk'
  local waited=0
  while kill -0 "$pid" 2>/dev/null; do
    if [ "$waited" -ge "$STOP_TIMEOUT" ]; then
      echo
      echo "It didn't stop within ${STOP_TIMEOUT}s, so forcing it. The database is safe: SQLite rolls back any unfinished write."
      kill -9 "$pid" 2>/dev/null
      break
    fi
    printf '.'
    sleep 1
    waited=$((waited + 1))
  done
  rm -f "$PID_FILE"
  echo
  echo "Order Desk stopped"
}

status() {
  local pid
  if ! pid="$(running_pid)"; then
    echo "Order Desk is not running"
    # 3 is the conventional exit code for "not running".
    return 3
  fi
  echo "Order Desk is running"
  echo "  PID:      $pid"
  echo "  Uptime:   $(ps -o etime= -p "$pid" | tr -d ' ')"
  echo "  URL:      http://localhost:$PORT"
  echo "  Data:     $DATA_DIR"
  echo "  Database: $DATA_DIR/orderdesk.db"
  echo "  Logs:     $LOG_FILE"

  local body
  if ! body="$(curl -fsS -m 10 "$STATUS_URL" 2>/dev/null)"; then
    echo "  The process is up, but it isn't answering on port $PORT. It may still be starting. Check: $0 logs"
    return 1
  fi
  if grep -q '"setupRequired":true' <<<"$body"; then
    echo "  Setup:    not done yet. Open http://localhost:$PORT on this machine."
  fi
  if curl -fsS -m 3 http://127.0.0.1:11434/api/version >/dev/null 2>&1; then
    echo "  Ollama:   reachable"
  else
    echo "  Ollama:   NOT reachable at 127.0.0.1:11434"
  fi
}

logs() {
  local follow=0 lines=100 arg
  for arg in "$@"; do
    case "$arg" in
      -f|--follow) follow=1 ;;
      *[!0-9]*|'') echo "Usage: $0 logs [-f] [lines]" >&2; return 2 ;;
      *) lines="$arg" ;;
    esac
  done
  if [ ! -f "$LOG_FILE" ]; then
    echo "No log file yet at $LOG_FILE"
    return 0
  fi
  if [ "$follow" -eq 1 ]; then
    exec tail -n "$lines" -f "$LOG_FILE"
  else
    tail -n "$lines" "$LOG_FILE"
  fi
}

usage() {
  echo "Usage: $0 {start|stop|restart|status|logs [-f] [lines]}" >&2
  return 2
}

command="${1:-}"
[ $# -gt 0 ] && shift
# The voice service (local speech recognition and speech for the phone assistant) runs alongside when installed.
VOICE="$ROOT/voice/voice.sh"
voice() {
  if [ -x "$VOICE" ] && [ -x "$ROOT/voice/.venv/bin/python" ]; then "$VOICE" "$1"; fi
}
case "$command" in
  start) start && voice start ;;
  stop) voice stop; stop ;;
  restart) stop && start && voice start ;;
  status) status; voice status ;;
  logs) logs "$@" ;;
  *) usage ;;
esac
