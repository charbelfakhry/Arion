#!/usr/bin/env bash
# Runs Arion against a private PostgreSQL cluster. Never inherits a developer's database URL.
# The cluster is disposable unless ARION_DATA_DIR names a directory to keep it in, which is
# what backfill and training need so history survives between runs.
#   dev       build, then run with the live Ladbrokes schedule (serves frontend/build/web if built)
#   test      SQL invariants, every Java test including the DB tests, and a dump/restore check
#   backfill  run with history backfill: ARION_BACKFILL_DAYS (default and most 14) past race days;
#             Ladbrokes keeps two weeks, so rerun it within two weeks to keep a record without gaps
#   backtest  replay the selection engine over the kept cluster's finished races, as each stood an
#             hour out, and report how its picks did: ARION_BACKTEST_DAYS (default 180) past days
#             (the report says which of them the cluster actually holds);
#             the report goes to $ARION_DATA_DIR/backtest.json. Fetches nothing: backfill first
#   train     fit the race model on the kept cluster's settled assessments and register it
#   role      role EMAIL USER|ADMIN on the kept cluster: the only way to make an administrator
#   check     everything CI runs: formatting, test, the ML tests and the web app's checks
#   contract  record the API samples in contract/ afresh (after an intended change to a DTO);
#             then make frontend/test/contract_test.dart pass
# The model service starts with dev and backfill when the ML venv (ARION_VENV, default
# .local/venv, from ml/requirements.txt) is installed. dev and backfill also rebuild the web app
# when Flutter is installed and frontend/ changed (ARION_SKIP_BUILD=1 skips both builds).
set -euo pipefail
cd "$(dirname "$0")/.."
mode=${1:-dev}
case "$mode" in dev|test|backfill|backtest|train|role|check|contract) ;; *) echo "Usage: $0 [dev|test|backfill|backtest|train|role|check|contract]" >&2; exit 2 ;; esac
venv=${ARION_VENV:-.local/venv}

if [[ $mode == check ]]; then
  # The same gates as .github/workflows/verify.yml, stopping at the first failure.
  (cd backend && ./mvnw -B -ntp -q spotless:check)
  "$0" test
  if [[ -x "$venv/bin/python" ]]; then
    "$venv/bin/python" -m pytest -q ml
  else
    echo "Skipping the ML tests: no venv at $venv" >&2
  fi
  if command -v flutter >/dev/null; then
    (cd frontend && flutter pub get --enforce-lockfile >/dev/null \
      && dart format --output=none --set-exit-if-changed lib test \
      && flutter analyze --no-pub && flutter test --no-pub \
      && flutter build web --release --no-web-resources-cdn --no-pub)
  else
    echo "Skipping the web app checks: Flutter is not installed" >&2
  fi
  if command -v shellcheck >/dev/null; then shellcheck scripts/local.sh; fi
  echo "All checks passed"
  exit 0
fi
pg=${PG_BIN:-$(pg_config --bindir)}
[[ -x "$pg/initdb" ]] || { echo "Set PG_BIN to a PostgreSQL bin directory" >&2; exit 1; }
data=${ARION_DATA_DIR:-}
[[ $mode == test || $mode == contract ]] && data=""   # tests always start from nothing
if [[ ( $mode == train || $mode == backtest ) && -z $data ]]; then
  echo "$mode needs ARION_DATA_DIR: the cluster that backfill filled" >&2; exit 2
fi
if [[ $mode == role ]]; then
  [[ -n $data && $# == 3 && ${3:-} =~ ^(USER|ADMIN)$ ]] || {
    echo "Usage: ARION_DATA_DIR=... $0 role EMAIL USER|ADMIN" >&2; exit 2; }
fi
umask 077
temp=$(mktemp -d "${TMPDIR:-/tmp}/arion.XXXXXXXX")
if [[ -n $data ]]; then
  mkdir -p "$data"
  cluster="$data/pg"
else
  cluster="$temp/pg"
fi
children=""
cleanup() {
  for pid in $children; do kill -TERM "$pid" 2>/dev/null || true; done
  for pid in $children; do wait "$pid" 2>/dev/null || true; done
  if [[ -f "$cluster/postmaster.pid" ]]; then
    "$pg/pg_ctl" -D "$cluster" -m fast -w stop >/dev/null || return
  fi
  if [[ -d "$temp" && "$temp" == */arion.???????? ]]; then
    rm -rf -- "$temp"
  fi
}
trap cleanup EXIT
trap 'exit 130' INT TERM
secret() { python3 -c 'import secrets;print(secrets.token_hex(24))'; }
unset PGSERVICE PGPASSWORD PGOPTIONS SPRING_APPLICATION_JSON SPRING_PROFILES_ACTIVE
unset SPRING_DATASOURCE_URL SPRING_DATASOURCE_USERNAME SPRING_DATASOURCE_PASSWORD SERVER_ADDRESS
unset ARION_TEST_DB_URL ARION_ML_URL ARION_ML_TOKEN ARION_ML_DSN
fresh=0
if [[ -n $data && -f "$data/secrets.env" && -f "$cluster/PG_VERSION" ]]; then
  # shellcheck disable=SC1091
  source "$data/secrets.env"
else
  fresh=1
  port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
  ARION_MIGRATOR_PASSWORD=$(secret)
  ARION_DB_PASSWORD=$(secret)
  ARION_ML_DB_PASSWORD=$(secret)
  "$pg/initdb" -D "$cluster" --username=local_admin --auth-host=scram-sha-256 --auth-local=trust \
    --pwfile=<(secret) --encoding=UTF8 --locale=C --no-sync >/dev/null
  if [[ -n $data ]]; then
    printf 'port=%s\nARION_MIGRATOR_PASSWORD=%s\nARION_DB_PASSWORD=%s\nARION_ML_DB_PASSWORD=%s\n' \
      "$port" "$ARION_MIGRATOR_PASSWORD" "$ARION_DB_PASSWORD" "$ARION_ML_DB_PASSWORD" > "$data/secrets.env"
  fi
fi
export ARION_MIGRATOR_USER=arion_owner ARION_DB_USER=arion_app ARION_BIND=127.0.0.1
export ARION_DB_URL="jdbc:postgresql://127.0.0.1:$port/arion_local"
export ARION_MIGRATOR_PASSWORD ARION_DB_PASSWORD ARION_ML_DB_PASSWORD
"$pg/pg_ctl" -D "$cluster" -l "$temp/postgres.log" \
  -o "-c listen_addresses=127.0.0.1 -c unix_socket_directories='$temp' -p $port" -w start >/dev/null
export PGHOST="$temp" PGPORT="$port" PGUSER=local_admin PGDATABASE=arion_local
if [[ $fresh == 1 ]]; then
  "$pg/psql" -Xq -v ON_ERROR_STOP=1 -d postgres <<SQL
CREATE ROLE arion_owner LOGIN PASSWORD '$ARION_MIGRATOR_PASSWORD';
CREATE ROLE arion_app LOGIN PASSWORD '$ARION_DB_PASSWORD';
CREATE ROLE arion_ml LOGIN PASSWORD '$ARION_ML_DB_PASSWORD';
CREATE DATABASE arion_local OWNER arion_owner;
SQL
  "$pg/psql" -Xq -v ON_ERROR_STOP=1 -c 'REVOKE CREATE ON SCHEMA public FROM PUBLIC;'
fi
export ARION_ML_DSN="postgresql://arion_ml:$ARION_ML_DB_PASSWORD@127.0.0.1:$port/arion_local"
ml_ready() { [[ -x "$venv/bin/python" ]] && "$venv/bin/python" -c 'import fastapi, numpy, psycopg, scipy, uvicorn' 2>/dev/null; }

if [[ $mode == train ]]; then
  ml_ready || { echo "Install the ML venv: python3 -m venv $venv && $venv/bin/pip install -r ml/requirements.txt" >&2; exit 1; }
  "$venv/bin/python" -m ml.train ${ARION_MIN_RACES:+--min-races "$ARION_MIN_RACES"}
  exit $?
fi

if [[ $mode == role ]]; then
  # Owner only: the app role cannot change roles. Signs the client out everywhere.
  # Through stdin, where psql quotes the variables safely (:'name').
  changed=$("$pg/psql" -XAtq -v ON_ERROR_STOP=1 -U arion_owner -v email="$2" -v role="$3" \
    <<< "SELECT arion.set_role(:'email', :'role')")
  [[ $changed == t ]] || { echo "No client with that email" >&2; exit 1; }
  echo "$2 is now $3"
  exit 0
fi

if [[ $mode == contract ]]; then
  "$pg/createdb" -O arion_owner arion_test
  (cd backend && ARION_CONTRACT_WRITE=1 \
    ARION_TEST_DB_URL="jdbc:postgresql://127.0.0.1:$port/arion_test" \
    ARION_TEST_OWNER_USER=arion_owner ARION_TEST_OWNER_PASSWORD="$ARION_MIGRATOR_PASSWORD" \
    ARION_TEST_APP_USER=arion_app ARION_TEST_APP_PASSWORD="$ARION_DB_PASSWORD" \
    ./mvnw -B -ntp -q -Dtest=ContractTest -Dsurefire.failIfNoSpecifiedTests=false test)
  echo "contract/ recorded; run the app's tests next"
  exit 0
fi

if [[ $mode == test ]]; then
  # 1. Migrations apply as the owner, and the invariants hold for the least-privileged app role.
  "$pg/createdb" -O arion_owner arion_invariants
  for migration in backend/src/main/resources/db/migration/V*.sql; do
    "$pg/psql" -Xq -v ON_ERROR_STOP=1 -U arion_owner -d arion_invariants -f "$migration" >/dev/null
  done
  "$pg/psql" -XAq -v ON_ERROR_STOP=1 -U arion_app -d arion_invariants \
    -f backend/src/test/resources/db/invariants.sql
  # 2. Every Java test; the DB tests use their own database, emptied per test.
  "$pg/createdb" -O arion_owner arion_test
  (cd backend && ARION_TEST_DB_URL="jdbc:postgresql://127.0.0.1:$port/arion_test" \
    ARION_TEST_OWNER_USER=arion_owner ARION_TEST_OWNER_PASSWORD="$ARION_MIGRATOR_PASSWORD" \
    ARION_TEST_APP_USER=arion_app ARION_TEST_APP_PASSWORD="$ARION_DB_PASSWORD" \
    ./mvnw -B -ntp verify)
  # 3. A backup restores to an identical database.
  "$pg/pg_dump" -Fc -d arion_test -f "$temp/backup.dump"
  "$pg/createdb" arion_restore
  "$pg/pg_restore" --exit-on-error -d arion_restore "$temp/backup.dump"
  for database in arion_test arion_restore; do
    "$pg/psql" -XAtq -d "$database" -v ON_ERROR_STOP=1 > "$temp/$database.check" <<'SQL'
SELECT race_id, status, version FROM arion.race ORDER BY race_id;
SELECT runner_id, horse_id, number, scratched_at FROM arion.runner ORDER BY runner_id;
SELECT horse_id, run_date, track, speed_figure FROM arion.past_run ORDER BY 1, 2, 3;
SELECT run_id, runner_id, final_prob FROM arion.runner_assessment ORDER BY 1, 2;
SELECT race_id, kind, runner_id, rationale FROM arion.selection ORDER BY 1, 2;
SELECT event_id, kind, race_id FROM arion.domain_event ORDER BY event_id;
SQL
  done
  test -s "$temp/arion_test.check"
  diff "$temp/arion_test.check" "$temp/arion_restore.check"
  echo "PostgreSQL restore verified"
  exit 0
fi

if [[ ${ARION_SKIP_BUILD:-0} != 1 ]]; then
  (cd backend && ./mvnw -B -ntp -DskipTests package)
  # The web app, when its sources are newer than the build. Self-contained (no CDN): the page's
  # Content-Security-Policy only lets Arion's own files run.
  # A stamp, not main.dart.js: Flutter keeps an output's old timestamp when its bytes are unchanged.
  stamp=frontend/build/web/.arion-built
  if command -v flutter >/dev/null && { [[ ! -f $stamp ]] || [[ -n $(find frontend/lib frontend/web \
      frontend/assets frontend/pubspec.yaml frontend/pubspec.lock -newer "$stamp" -print -quit) ]]; }; then
    (cd frontend && flutter pub get --enforce-lockfile >/dev/null \
      && flutter build web --release --no-web-resources-cdn) && touch "$stamp"
  fi
fi
if [[ $mode == backfill ]]; then
  export ARION_BACKFILL_DAYS=${ARION_BACKFILL_DAYS:-14}
fi
if [[ $mode == backtest ]]; then
  # A batch run over stored data: no schedule, no stream, no model, no fixed port; exits when done.
  export ARION_BACKTEST_DAYS=${ARION_BACKTEST_DAYS:-180} ARION_BACKTEST_REPORT="$data/backtest.json"
  export ARION_JOBS=false ARION_EVENTS=false ARION_BACKFILL_DAYS=0 ARION_PORT=0
fi
if [[ $mode != backtest ]] && ml_ready; then
  ARION_ML_TOKEN=$(secret)
  ml_port=$(python3 -c 'import socket; s=socket.socket(); s.bind(("127.0.0.1",0)); print(s.getsockname()[1])')
  ARION_ML_PORT=$ml_port ARION_ML_TOKEN=$ARION_ML_TOKEN "$venv/bin/python" -m ml.service \
    > "$temp/ml.log" 2>&1 &
  children="$! $children"
  export ARION_ML_URL="http://127.0.0.1:$ml_port" ARION_ML_TOKEN
elif [[ $mode != backtest ]]; then
  echo "Model service off: install the ML venv to enable it ($venv, ml/requirements.txt)" >&2
fi
# Web push: a VAPID key pair, kept with the data so browser subscriptions survive restarts.
b64url() { base64 | tr '+/' '-_' | tr -d '=\n'; }
if [[ -z ${ARION_VAPID_PUBLIC:-} ]]; then
  if [[ -n $data && -f "$data/vapid.env" ]]; then
    # shellcheck disable=SC1091
    source "$data/vapid.env"
  else
    openssl ecparam -name prime256v1 -genkey -noout -out "$temp/vapid.pem" 2>/dev/null
    # SEC1 DER: 7 header bytes, then the 32-byte private scalar; the public key is the last 65.
    ARION_VAPID_PRIVATE=$(openssl ec -in "$temp/vapid.pem" -outform DER 2>/dev/null | tail -c +8 | head -c 32 | b64url)
    ARION_VAPID_PUBLIC=$(openssl ec -in "$temp/vapid.pem" -pubout -outform DER 2>/dev/null | tail -c 65 | b64url)
    rm -f "$temp/vapid.pem"
    if [[ -n $data ]]; then
      printf 'ARION_VAPID_PUBLIC=%s\nARION_VAPID_PRIVATE=%s\n' \
        "$ARION_VAPID_PUBLIC" "$ARION_VAPID_PRIVATE" > "$data/vapid.env"
    fi
  fi
fi
export ARION_VAPID_PUBLIC ARION_VAPID_PRIVATE ARION_VAPID_SUBJECT=${ARION_VAPID_SUBJECT:-https://localhost}
# Spring Boot loads classes lazily. A second Maven build must not replace this running JAR.
cp backend/target/arion-0.1.0-SNAPSHOT.jar "$temp/arion.jar"
flags=()
if [[ -d frontend/build/web ]]; then
  flags+=(--spring.web.resources.static-locations=file:./frontend/build/web/)
fi
java -jar "$temp/arion.jar" ${flags[@]+"${flags[@]}"} &
children="$! $children"
wait "$!"
