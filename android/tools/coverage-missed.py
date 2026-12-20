#!/usr/bin/env python3
"""Print the lines and branches each class still misses, from the JaCoCo XML.

The CSV gives a number per class; this gives the lines, which is what the next test needs.

    python3 android/tools/coverage-missed.py [path/to/jacocoTestReport.xml]
"""

import sys
import xml.etree.ElementTree as ET

DEFAULT = "android/app/build/reports/jacoco/jacocoTestReport/jacocoTestReport.xml"


def dump(path, wanted):
    """Print every line element of one source file, covered or not."""
    root = ET.parse(path).getroot()
    for package in root.findall("package"):
        for found in package.findall("sourcefile"):
            if found.get("name") != wanted:
                continue
            for line in found.findall("line"):
                print(
                    f"  line {line.get('nr')}: "
                    f"mi={line.get('mi')} ci={line.get('ci')} "
                    f"mb={line.get('mb')} cb={line.get('cb')}"
                )
    return 0


def main(argv):
    path = argv[1] if len(argv) > 1 else DEFAULT
    if len(argv) > 2:
        return dump(path, argv[2])
    try:
        root = ET.parse(path).getroot()
    except FileNotFoundError:
        print(f"no coverage report at {path}: the unit tests did not run")
        return 0
    # Line data lives on the source file in JaCoCo's XML, not on the class element.
    for package in root.findall("package"):
        for found in package.findall("sourcefile"):
            name = found.get("name", "")
            missed_lines = []
            missed_branches = []
            for line in found.findall("line"):
                # A line with some covered instructions is partially covered and counts as covered;
                # only a line with none is missing, and a branch is missing when mb is above zero.
                if int(line.get("ci", "0")) == 0:
                    missed_lines.append(line.get("nr"))
                if int(line.get("mb", "0")) > 0:
                    missed_branches.append(line.get("nr"))
            if not missed_lines and not missed_branches:
                continue
            print(name)
            if missed_lines:
                print(f"  lines    {', '.join(missed_lines)}")
            if missed_branches:
                print(f"  branches {', '.join(missed_branches)}")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
