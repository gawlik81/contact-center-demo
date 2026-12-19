#!/bin/bash
# BE-292 - LZ4 benchmark on throwaway containers. Not part of the test suite.
# Prereq: JDK 25 (javac) on the host, docker, and ~/.m2 populated (the script builds ./lib itself, offline first).
# Uses only containers/network named cc-be292-*; never touches the demo stack.
# Full log (incl. stderr) goes to ./run-<timestamp>.log (git-ignored); result lines are prefixed MICRO/RESULT/MAPS/E2E.
set -euo pipefail
cd "$(dirname "$0")"
A=eclipse-temurin:25-jre-alpine; G=eclipse-temurin:25-jre; CH=clickhouse/clickhouse-server:24.3
NET=cc-be292-net; CHC=cc-be292-ch
LOG="run-$(date +%Y%m%d-%H%M%S).log"
# trap FIRST, so a failure at any later step cleans up whatever was already created
cleanup() { docker rm -f "$CHC" >/dev/null 2>&1 || true; docker network rm "$NET" >/dev/null 2>&1 || true; }
trap cleanup EXIT
log() { echo "$@" | tee -a "$LOG"; }

# 1. client classpath: runtime deps of backend/app (clickhouse-jdbc 0.6.5, at.yawk.lz4:lz4-java 1.10.4, ...)
if [ ! -d lib ] || [ -z "$(ls lib 2>/dev/null)" ]; then
  ( cd ../../backend && mvn -o -q dependency:copy-dependencies -pl app -DoutputDirectory="$OLDPWD/lib" -DincludeScope=runtime ) \
    || ( cd ../../backend && mvn -q dependency:copy-dependencies -pl app -DoutputDirectory="$OLDPWD/lib" -DincludeScope=runtime )
fi
mkdir -p classes && javac -cp 'lib/*' -d classes Lz4Bench.java MapsCheck.java

# 2. images (pull, then record digests - tags are mutable)
for i in $A $G $CH; do docker pull -q "$i" >/dev/null; log "IMAGE $i $(docker image inspect --format '{{index .RepoDigests 0}}' "$i")"; done

J=(java --enable-native-access=ALL-UNNAMED -cp '/w/classes:/w/lib/*')
# production image runs as USER ccapp (Dockerfile.backend: addgroup -S / adduser -S -> uid 100, gid 101 on alpine)
U=(--user 100:101)
for img in $A $G; do   # (a) microbenchmark + which LZ4 instance is selected
  log "== micro $img"
  docker run --rm --name "cc-be292-micro-$RANDOM" -v "$PWD:/w:ro" --cpus=1 "$img" "${J[@]}" Lz4Bench micro 500 2>&1 | tee -a "$LOG"
  log "== maps $img (default / noexec tmp / read-only rootfs), non-root"
  docker run --rm --name "cc-be292-maps-$RANDOM" "${U[@]}" -v "$PWD:/w:ro" "$img" "${J[@]}" MapsCheck 2>&1 | tee -a "$LOG"
  docker run --rm --name "cc-be292-maps-$RANDOM" "${U[@]}" -v "$PWD:/w:ro" --tmpfs /tmp:rw,noexec "$img" "${J[@]}" MapsCheck 2>&1 | tee -a "$LOG"
  docker run --rm --name "cc-be292-maps-$RANDOM" "${U[@]}" -v "$PWD:/w:ro" --read-only "$img" "${J[@]}" MapsCheck 2>&1 | tee -a "$LOG"
done

# (b) end-to-end insert into a throwaway ClickHouse (same tag as docker-compose.yml); data dir on tmpfs (RAM)
# so the run does not depend on free space in /var/lib/docker (a full docker disk gave NOT_ENOUGH_SPACE)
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

e2e() {  # label image url-suffix [extra docker run args...]
  local label=$1 img=$2 url=$3; shift 3
  for r in 1 2 3; do
    # fresh table every run: TRUNCATE keeps old parts for minutes, which fills a small disk/tmpfs
    docker exec "$CHC" clickhouse-client -d contact_center_dw -q "DROP TABLE IF EXISTS contacts_dw SYNC"
    docker exec -i "$CHC" clickhouse-client -d contact_center_dw -n < contacts_dw.sql
    docker run --rm --name "cc-be292-c$RANDOM" --network "$NET" --cpus=2 -v "$PWD:/w:ro" "$@" "$img" "${J[@]}" Lz4Bench e2e \
      "jdbc:clickhouse://$CHC:8123/contact_center_dw$url" 1000000 500 2>&1 | tee -a "$LOG" | { grep E2E || true; } | sed "s|^|$label |"
  done
}
for img in $A $G; do
  e2e "$img default" "$img" ""                      # driver default: request NOT compressed (decompress=false), response compressed (compress=true)
  e2e "$img lz4(JNI)" "$img" "?decompress=true"     # request LZ4-compressed, native lib loaded
  e2e "$img lz4(JavaSafe)" "$img" "?decompress=true" --tmpfs /tmp:rw,noexec   # noexec /tmp -> JNI cannot be loaded -> JavaSafe
done | tee -a "$LOG.summary"
echo "done; log: $LOG, summary: $LOG.summary"
