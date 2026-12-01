#!/bin/bash
# Starts the backend and frontend together. Press Ctrl+C to stop both.
cd "$(dirname "$0")" || exit 1

[ -f backend/.env ] && [ -d frontend/node_modules ] || { echo "Run ./setup.sh first." >&2; exit 1; }

for port in 8080 5173; do
  if command -v lsof >/dev/null 2>&1 && lsof -nP -iTCP:"$port" -sTCP:LISTEN >/dev/null 2>&1; then
    echo "Port $port is already in use. Stop that program first (is the app already running?):" >&2
    lsof -nP -iTCP:"$port" -sTCP:LISTEN >&2
    exit 1
  fi
done

# Job control is switched on only while launching a server. That gives each one its own process group,
# so we can stop it with everything it started, while Ctrl+C still reaches this script.
backend_pid=""
frontend_pid=""
stop() {
  trap - INT TERM HUP EXIT
  echo
  echo "Stopping RecruitDesk..."
  for pid in $frontend_pid $backend_pid; do kill -TERM -- "-$pid" 2>/dev/null; done
  wait 2>/dev/null
}
trap 'stop; exit 0' INT TERM HUP
trap stop EXIT

echo "Starting the backend (the first run can take a few minutes)..."
set -m
sh backend/run-dev.sh </dev/null &
backend_pid=$!
set +m

waited=0
until curl -s -m 2 http://127.0.0.1:8080/api/health >/dev/null 2>&1; do
  kill -0 "$backend_pid" 2>/dev/null || { echo "The backend stopped. See the error above." >&2; exit 1; }
  [ "$waited" -lt 600 ] || { echo "The backend did not start in time." >&2; exit 1; }
  sleep 2
  waited=$((waited + 2))
done

echo "Starting the frontend..."
set -m
npm --prefix frontend run dev </dev/null &
frontend_pid=$!
set +m

waited=0
until curl -s -m 2 http://localhost:5173/ >/dev/null 2>&1; do
  kill -0 "$frontend_pid" 2>/dev/null || { echo "The frontend stopped. See the error above." >&2; exit 1; }
  [ "$waited" -lt 60 ] || { echo "The frontend did not start in time." >&2; exit 1; }
  sleep 1
  waited=$((waited + 1))
done

cat <<'READY'

RecruitDesk is running.

  Home                    http://localhost:5173
  Candidate registration  http://localhost:5173/register
  HR portal               http://localhost:5173/hr
  Development outbox      http://localhost:5173/dev/outbox

Press Ctrl+C to stop.

READY

# Stop everything if either server exits.
while kill -0 "$backend_pid" 2>/dev/null && kill -0 "$frontend_pid" 2>/dev/null; do sleep 2; done
echo "A server stopped unexpectedly. See the output above." >&2
exit 1
