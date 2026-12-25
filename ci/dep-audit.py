#!/usr/bin/env python3
"""Dependency vulnerability check: resolved runtime classpath (from `gradlew dependencies`) -> OSV.dev batch query. Prints DEP_AUDIT lines; exit 1 only with --fail and a finding."""
import sys, re, json, urllib.request
tree = open(sys.argv[1], encoding="utf-8", errors="replace").read()
deps = set()
for m in re.finditer(r"([\w.\-]+):([\w.\-]+):([\w.\-]+)(?: -> ([\w.\-]+))?", tree):
    g, a, v, r = m.groups(); ver = r or v
    if re.match(r"^\d", ver): deps.add((g, a, ver))
deps = sorted(deps)
print(f"DEP_AUDIT: checking {len(deps)} resolved artifacts against OSV.dev")
vulns = {}
for i in range(0, len(deps), 100):
    chunk = deps[i:i + 100]
    body = json.dumps({"queries": [{"package": {"name": f"{g}:{a}", "ecosystem": "Maven"}, "version": v} for g, a, v in chunk]}).encode()
    req = urllib.request.Request("https://api.osv.dev/v1/querybatch", body, {"Content-Type": "application/json"})
    res = json.load(urllib.request.urlopen(req, timeout=60))
    for d, r in zip(chunk, res["results"]):
        ids = [x["id"] for x in r.get("vulns", [])]
        if ids: vulns[d] = ids
for (g, a, v), ids in vulns.items(): print(f"DEP_AUDIT_VULN {g}:{a}:{v} -> {', '.join(ids[:8])}")
print(f"DEP_AUDIT_RESULT: artifacts={len(deps)} with_known_vulns={len(vulns)}")
sys.exit(1 if vulns and "--fail" in sys.argv else 0)
