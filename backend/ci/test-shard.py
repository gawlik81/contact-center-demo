#!/usr/bin/env python3
"""Splits the backend test classes into CI shards (job backend-tests in .github/workflows/ci.yml).

  test-shard.py select INDEX TOTAL   print the surefire includes of one shard (INDEX from 1)
  test-shard.py check  INDEX TOTAL   after the run: fail when a selected class has no surefire report

The classes are found on disk, so a new test class always lands in exactly one shard. The weights
(test-weights.txt, seconds) only balance the shards: a missing or outdated entry is harmless.
"""
import re
import sys
from pathlib import Path

BACKEND = Path(__file__).resolve().parent.parent
TESTS = BACKEND / "app/src/test/java"
REPORTS = BACKEND / "app/target/surefire-reports"
WEIGHTS = Path(__file__).with_name("test-weights.txt")
DEFAULT_WEIGHT = 0.5
# Default includes of surefire: **/Test*.java, **/*Test.java, **/*Tests.java, **/*TestCase.java
TEST_FILE = re.compile(r"(Test.*|.*(Test|Tests|TestCase))\.java")
# Helpers whose names match the pattern but contain no tests: the only files allowed to have no report
HELPERS = {
    "com/contactcenter/support/TestcontainersSupport.java",
    "com/contactcenter/domain/plugin/TestJarBuilder.java",
}


def shard(index, total):
    # surefire.includesFile applies to every module of the build, and the list holds only app classes
    if (BACKEND / "plugin-sdk/src/test").exists():
        sys.exit("::error::plugin-sdk has tests now: the shards would skip them, extend test-shard.py")
    classes = [p.relative_to(TESTS).as_posix() for p in TESTS.rglob("*.java") if TEST_FILE.fullmatch(p.name)]
    if not classes:
        sys.exit(f"No test classes under {TESTS}")
    weights = {}
    for line in WEIGHTS.read_text().splitlines():
        if line and not line.startswith("#"):
            seconds, name = line.split()
            weights[name] = float(seconds)
    # Longest first, each to the least loaded shard; ties are resolved by name, so every job of a
    # run computes the same split.
    shards = [[0.0, []] for _ in range(total)]
    for name in sorted(classes, key=lambda c: (-weights.get(c, DEFAULT_WEIGHT), c)):
        target = min(shards, key=lambda s: s[0])
        target[0] += weights.get(name, DEFAULT_WEIGHT)
        target[1].append(name)
    load, selected = shards[index - 1]
    print(f"Shard {index}/{total}: {len(selected)} of {len(classes)} classes, about {load:.0f} s", file=sys.stderr)
    return sorted(selected)


def check(selected):
    reports = {p.name[len("TEST-"):-len(".xml")].split("$")[0] for p in REPORTS.glob("TEST-*.xml")}
    missing = [c for c in selected
               if c not in HELPERS and c[:-len(".java")].replace("/", ".") not in reports]
    if missing:
        sys.exit("::error::Selected test classes without a surefire report: " + ", ".join(missing))
    print(f"All {len(selected)} selected classes were run")


if __name__ == "__main__":
    if len(sys.argv) != 4 or sys.argv[1] not in ("select", "check"):
        sys.exit(__doc__)
    number, count = int(sys.argv[2]), int(sys.argv[3])
    if not 1 <= number <= count:
        sys.exit(f"Shard {number} is not within 1..{count}")
    if sys.argv[1] == "select":
        print("\n".join(shard(number, count)))
    else:
        check(shard(number, count))
