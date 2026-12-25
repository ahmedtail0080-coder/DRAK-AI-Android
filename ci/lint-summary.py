#!/usr/bin/env python3
"""Prints Android Lint results from the XML report into the CI log and step summary (nothing hidden). Exit 1 when Errors/Fatal exist and --fail-on-error is given."""
import sys, os, collections
import xml.etree.ElementTree as ET
path = sys.argv[1]; fail = "--fail-on-error" in sys.argv
if not os.path.exists(path): print("LINT_COUNTS: report missing"); sys.exit(1)
issues = ET.parse(path).getroot().findall("issue")
by = collections.Counter(i.get("severity") for i in issues)
line = "LINT_COUNTS: " + " ".join(f"{k}={v}" for k, v in sorted(by.items())) + f" total={len(issues)}"
print(line)
ids = collections.Counter((i.get("severity"), i.get("id")) for i in issues)
for (sev, iid), n in sorted(ids.items(), key=lambda x: (x[0][0] != "Error" and x[0][0] != "Fatal", -x[1])): print(f"LINT {sev} {iid} x{n}")
for i in issues:
    if i.get("severity") in ("Error", "Fatal"):
        loc = i.find("location"); print(f"LINT_ERROR {i.get('id')}: {i.get('message')[:200]} @ {loc.get('file') if loc is not None else '?'}:{loc.get('line') if loc is not None else '?'}")
s = os.environ.get("GITHUB_STEP_SUMMARY")
if s: open(s, "a").write("### " + line + "\n")
sys.exit(1 if fail and (by.get("Error", 0) or by.get("Fatal", 0)) else 0)
