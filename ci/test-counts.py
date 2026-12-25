#!/usr/bin/env python3
"""Sums JUnit XML results under the given dirs. Prints real counts; nothing is estimated."""
import sys, glob, xml.etree.ElementTree as ET
label, dirs = sys.argv[1], sys.argv[2:]
t = f = e = s = 0; files = 0
for d in dirs:
    for p in glob.glob(d + "/**/*.xml", recursive=True):
        try: r = ET.parse(p).getroot()
        except Exception: continue
        for ts in ([r] if r.tag == "testsuite" else r.iter("testsuite")):
            if ts.get("tests") is None: continue
            files += 1; t += int(ts.get("tests")); f += int(ts.get("failures", 0)); e += int(ts.get("errors", 0)); s += int(ts.get("skipped", 0))
line = f"TEST_COUNTS {label}: tests={t} passed={t-f-e-s} failed={f+e} skipped={s} suites={files}"
print(line)
import os
if os.environ.get("GITHUB_STEP_SUMMARY"):
    open(os.environ["GITHUB_STEP_SUMMARY"], "a").write("### " + line + "\n")
