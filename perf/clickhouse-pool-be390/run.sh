#!/bin/bash
# BE-390 - cost of a connection per batch (DriverManagerDataSource) vs shared connection vs Hikari pool, on throwaway containers.
# Not part of the test suite. Prereq: JDK 25 (javac), docker, ~/.m2 populated. Uses only containers/network named be390-*;
# never touches the demo stack (cc-*). Full log: ./run-<timestamp>.log (git-ignored); result lines are prefixed E2E.
set -euo pipefail
cd "$(dirname "$0")"
ROWS=${ROWS:-1000000}; BATCH=${BATCH:-500}; REPS=${REPS:-3}
A=eclipse-temurin:25-jre-alpine; CH=clickhouse/clickhouse-server:24.3   # CH tag = docker-compose.yml, A = backend runtime image
SUF=$RANDOM; NET=be390-net-$SUF; CHC=be390-ch-$SUF
LOG="run-$(date +%Y%m%d-%H%M%S).log"
cleanup() { docker rm -f "$CHC" >/dev/null 2>&1 || true; docker network rm "$NET" >/dev/null 2>&1 || true; }
trap cleanup EXIT
log() { echo "$@" | tee -a "$LOG"; }

if [ ! -d lib ] || [ -z "$(ls lib 2>/dev/null)" ]; then
  ( cd ../../backend && mvn -o -q dependency:copy-dependencies -pl app -DoutputDirectory="$OLDPWD/lib" -DincludeScope=runtime ) \
    || ( cd ../../backend && mvn -q dependency:copy-dependencies -pl app -DoutputDirectory="$OLDPWD/lib" -DincludeScope=runtime )
fi
mkdir -p classes && javac -cp 'lib/*' -d classes PoolBench.java
for i in $A $CH; do docker pull -q "$i" >/dev/null; log "IMAGE $i $(docker image inspect --format '{{index .RepoDigests 0}}' "$i")"; done

docker network create "$NET" >/dev/null
docker run -d --name "$CHC" --network "$NET" --cpus=2 --memory=6g --tmpfs /var/lib/clickhouse:rw,size=3g -e CLICKHOUSE_SKIP_USER_SETUP=1 "$CH" >/dev/null
ready=0
for _ in $(seq 1 30); do
  if docker exec "$CHC" clickhouse-client -q "SELECT 1" >/dev/null 2>&1; then ready=1; break; fi
  sleep 2
done
[ "$ready" = 1 ] || { echo "ClickHouse did not become ready within 60 s" >&2; exit 1; }
docker exec "$CHC" clickhouse-client -q "CREATE DATABASE contact_center_dw"
docker exec -i "$CHC" clickhouse-client -d contact_center_dw -n < contacts_dw.sql

URL="jdbc:clickhouse://$CHC:8123/contact_center_dw"
# interleave variants per repetition so that machine noise hits all of them alike
for r in $(seq 1 "$REPS"); do
  for mode in perbatch single hikari; do
    docker exec "$CHC" clickhouse-client -d contact_center_dw -q "DROP TABLE IF EXISTS contacts_dw SYNC"
    docker exec -i "$CHC" clickhouse-client -d contact_center_dw -n < contacts_dw.sql
    docker run --rm --name "be390-c-$RANDOM" --network "$NET" --cpus=2 -v "$PWD:/w:ro" "$A" \
      java --enable-native-access=ALL-UNNAMED -cp '/w/classes:/w/lib/*' PoolBench "$mode" "$URL" "$ROWS" "$BATCH" 2>&1 \
      | tee -a "$LOG" | { grep E2E || true; } | sed "s|^|run$r |"
  done
done
echo "done; log: $LOG"
