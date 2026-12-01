#!/bin/bash
# One-time setup for a new developer. Safe to run again. Checks your tools; it does not install them.
# For macOS (also written for Linux, untested there). Windows is not supported.
cd "$(dirname "$0")" || exit 1
. scripts/find-java.sh

missing=0
ok()   { printf '  [ok]      %s\n' "$1"; }
bad()  { printf '  [missing] %s\n            Fix: %s\n' "$1" "$2"; missing=1; }
fail() { printf '\nSetup stopped: %s\n' "$1" >&2; exit 1; }

echo "1/4  Checking tools"
if find_java; then ok "Java 21 or newer"; else bad "Java 21 or newer" "install JDK 21, for example: brew install openjdk@21, then set JAVA_HOME"; fi
if command -v mvn >/dev/null 2>&1; then ok "Maven"; else bad "Maven" "brew install maven"; fi
node_major=$(node -v 2>/dev/null | sed 's/^v\([0-9]*\).*/\1/')
if [ -n "$node_major" ] && [ "$node_major" -ge 20 ]; then ok "Node.js 20 or newer"; else bad "Node.js 20 or newer" "brew install node@20"; fi
if command -v npm >/dev/null 2>&1; then ok "npm"; else bad "npm" "it comes with Node.js"; fi
if command -v psql >/dev/null 2>&1 && command -v createdb >/dev/null 2>&1 && command -v pg_isready >/dev/null 2>&1; then
  ok "PostgreSQL tools"
else
  bad "PostgreSQL tools (psql, createdb, pg_isready)" "brew install postgresql@16, then add its bin folder to PATH"
fi
command -v openssl >/dev/null 2>&1 || bad "openssl" "brew install openssl"
[ "$missing" -eq 0 ] || fail "install the missing tools, then run ./setup.sh again."

echo "2/4  Settings file"
if [ -f backend/.env ]; then
  ok "backend/.env already exists (left unchanged)"
else
  password=$(openssl rand -hex 12) || fail "could not generate a password."
  ( umask 077; sed "s/^APP_ADMIN_PASSWORD=.*/APP_ADMIN_PASSWORD=$password/" backend/.env.example > backend/.env )
  ok "created backend/.env with a new random HR password"
fi

if ! grep -q '^APP_ADMIN_PASSWORD=.' backend/.env; then
  echo "  [warning] APP_ADMIN_PASSWORD is empty in backend/.env, so no HR account will be created. Set it before starting."
fi

echo "3/4  Databases"
setting() { sed -n "s/^$1=//p" backend/.env | tail -n 1; }
[ -n "$(setting DB_USER)" ] && export PGUSER="$(setting DB_USER)"
[ -n "$(setting DB_PASSWORD)" ] && export PGPASSWORD="$(setting DB_PASSWORD)"
pg_isready -q -h localhost || fail "PostgreSQL is not running on localhost. On macOS: brew services start postgresql@16"
for db in recruiter recruiter_test; do
  found=$(psql -h localhost -d postgres -Atc "select 1 from pg_database where datname='$db'") \
    || fail "cannot connect to PostgreSQL. Set DB_USER and DB_PASSWORD in backend/.env, then run again."
  if [ "$found" = "1" ]; then
    ok "database $db already exists"
  else
    createdb -h localhost "$db" || fail "could not create database $db."
    ok "created database $db"
  fi
done

echo "4/4  Frontend packages"
npm --prefix frontend ci --no-fund --no-audit || fail "npm install failed."
ok "frontend packages installed"

cat <<'DONE'

Setup complete.

  Start the app:      ./start.sh
  HR email:           the APP_ADMIN_EMAIL line in backend/.env
  See your password:  grep APP_ADMIN_PASSWORD backend/.env

  The first backend start downloads Java libraries, so it can take a few minutes.
  If an HR account already existed in this database, its old password still applies.
DONE
