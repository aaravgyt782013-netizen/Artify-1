#!/usr/bin/env python3
"""Collects failed unit tests from Gradle JUnit XML reports into one text file."""

import glob
from datetime import datetime, timezone
import os
import sys
import xml.etree.ElementTree as ET

OUT = sys.argv[1] if len(sys.argv) > 1 else ".github/ci-diagnosis/last-run.txt"

lines = [
    f"CI diagnosis for run {os.environ.get('GITHUB_RUN_ID', 'local')} "
    f"at {datetime.now(timezone.utc).isoformat(timespec='seconds')}",
    "",
]

report_dirs = [
    "app/build/test-results/testDebugUnitTest",
    "app/build/test-results/testReleaseUnitTest",
]
count_failed = 0
for directory in report_dirs:
    for path in sorted(glob.glob(os.path.join(directory, "*.xml"))):
        try:
            root = ET.parse(path).getroot()
        except Exception as error:
            lines.append(f"unparsable {path}: {error}")
            continue
        suite = root.get("name", path)
        for case in root.iter("testcase"):
            failure = case.find("failure")
            if failure is None:
                failure = case.find("error")
            if failure is None:
                continue
            count_failed += 1
            lines.append(f"FAILED {suite} > {case.get('name')}")
            message = (failure.get("message") or "").strip()
            if message:
                lines.append(f"  message: {message[:500]}")
            body = (failure.text or "").strip()
            if body:
                lines.append("  " + body[:800].replace("\n", "\n  "))
            lines.append("")

if count_failed == 0:
    lines.append("No failed test cases found in the XML reports.")

os.makedirs(os.path.dirname(OUT), exist_ok=True)
with open(OUT, "w", encoding="utf-8") as fh:
    fh.write("\n".join(lines) + "\n")
print(f"wrote {OUT} ({count_failed} failures)")
