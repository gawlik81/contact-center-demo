---
name: be292-lz4-musl-review
description: BE-292 LZ4 on alpine/musl benchmark review 2026-12-19 - 4/5, key verified facts about lz4-java 1.10.4 and clickhouse-jdbc 0.6.5
metadata:
  type: project
---

BE-292 (branch chore/lz4-musl-benchmark): 4/5, decision "stay on alpine" follows from the data.

Verified facts: lz4-java (at.yawk) 1.10.4 bundles a glibc-built linux/amd64 .so (NEEDED libc.so.6) that nevertheless loads on 25-jre-alpine (JNI); read_only rootfs or noexec /tmp silently fall back to JavaSafe. unsafeInstance() returns JavaSafe, but unsafeInsecureInstance() is JavaUnsafe (note's "no JavaUnsafe" is imprecise). clickhouse-client 0.6.5: compress default TRUE (response), decompress default FALSE (request). Backend only INSERTs to ClickHouse via JdbcTemplate on DriverManagerDataSource (new connection per batch; bench used one connection).

Open: wrong-premise lives in TASKS-BACKEND/PROGRESS BE-292 text, not in pom.xml/MIGRACJA-JAVA25.md (follow-up misdirected); run.sh untested end-to-end (trap after create, grep under pipefail, no .gitignore for classes/lib); e2e CPU delta ~4x micro prediction so not "LZ4 share".

**How to apply:** if BE-291 or a lz4-java bump comes up, ask for a smoke check that fastestInstance() is JNI on alpine (silent fallback risk).
