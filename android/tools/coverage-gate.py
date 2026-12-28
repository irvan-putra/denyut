#!/usr/bin/env python3
"""The coverage gate: 100 on all four measures over the merged JaCoCo report.

Irvan, 28 December 2026: "no rachet please". So this is a fixed number, not a ratchet and not a
baseline: instructions, branches, functions and lines, all at 100, over the report this job builds
from the unit tests plus the instrumented classes. Nothing is excluded and there is no ignore list.

It is red until the figures close, and that is the point: the state is visible from the moment the
check exists. When it fails it names every source file that is short and by how much, so the next
test to write is the first line of the output rather than something to go and look up.

The report is android/app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml,
built by device-coverage.sh in the same job. A missing report fails the gate: a gate that cannot
read its own subject has measured nothing, and a pass there would be a lie.

Usage:
    python3 android/tools/coverage-gate.py
    python3 android/tools/coverage-gate.py --report path/to/mergedCoverageReport.xml
"""

import argparse
import os
import sys
import xml.etree.ElementTree as ET

DEFAULT_REPORT = (
    "android/app/build/reports/jacoco/mergedCoverageReport/mergedCoverageReport.xml"
)

# The four measures the gate covers, in the order they are printed.
MEASURES = (
    ("INSTRUCTION", "instructions"),
    ("BRANCH", "branches"),
    ("METHOD", "functions"),
    ("LINE", "lines"),
)


def counters(node):
    """The counters on one node, keyed by JaCoCo's type name."""
    found = {}
    for child in node:
        if child.tag != "counter":
            continue
        found[child.get("type")] = (
            int(child.get("missed") or 0),
            int(child.get("covered") or 0),
        )
    return found


def share(covered, total):
    return 100.0 * covered / total if total else 100.0


def main():
    parser = argparse.ArgumentParser(description="100 on all four measures, per file.")
    parser.add_argument("--report", default=DEFAULT_REPORT)
    args = parser.parse_args()

    if not os.path.exists(args.report):
        print(f"no report at {args.report}, so nothing was gated")
        return 1

    root = ET.parse(args.report).getroot()

    files = []
    for package in root.iter("package"):
        name = (package.get("name") or "").replace("/", ".")
        for source in package.findall("sourcefile"):
            path = f"{name}.{source.get('name')}" if name else (source.get("name") or "")
            files.append((path, counters(source)))

    if not files:
        print("the report has no source files, so nothing was gated")
        return 1

    total = {measure: [0, 0] for measure, _ in MEASURES}
    for _, found in files:
        for measure, _ in MEASURES:
            missed, covered = found.get(measure, (0, 0))
            total[measure][0] += missed
            total[measure][1] += covered

    figures = ", ".join(
        f"{total[measure][1]}/{total[measure][0] + total[measure][1]} {label} "
        f"({share(total[measure][1], total[measure][0] + total[measure][1]):.2f}%)"
        for measure, label in MEASURES
    )
    print(f"all sources ({len(files)} files): {figures}")

    short = []
    for path, found in files:
        gaps = []
        for measure, label in MEASURES:
            missed, covered = found.get(measure, (0, 0))
            if missed:
                gaps.append(f"{label} {missed} of {missed + covered} not covered")
        if gaps:
            short.append((path, gaps))

    if not short:
        print("coverage gate: every measure is at 100 over every source file")
        return 0

    print(f"coverage gate FAILED: {len(short)} file(s) below 100")
    for path, gaps in sorted(short):
        print(f"  {path}: " + "; ".join(gaps))
    print(
        "The gate is 100 on instructions, branches, functions and lines with nothing excluded: "
        "write the test, or delete the code a test cannot reach."
    )
    return 1


if __name__ == "__main__":
    sys.exit(main())
