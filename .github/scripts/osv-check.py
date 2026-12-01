#!/usr/bin/env python3
"""Fails when a dependency the API ships (at the exact version in use) has a published security advisory in OSV (https://osv.dev), which
aggregates GitHub Security Advisories, the NVD and others.

    ./mvnw -q -B dependency:list -DincludeScope=runtime -DoutputFile=deps.txt
    python3 .github/scripts/osv-check.py deps.txt [ignore-file]

The ignore file (default `.github/osv-ignore.txt`) holds one advisory id per line, with a comment saying why it does not apply; nothing is
ignored without a written reason. No third-party action is involved: only the Maven list and one HTTPS call to the public OSV API.
"""
import json
import re
import sys
import urllib.request

deps_file = sys.argv[1]
ignore_file = sys.argv[2] if len(sys.argv) > 2 else ".github/osv-ignore.txt"

packages = []
with open(deps_file) as handle:
    for line in handle:
        match = re.match(r"\s+([^:\s]+):([^:\s]+):jar:([^:\s]+):(compile|runtime)", line)
        if match:
            packages.append((f"{match.group(1)}:{match.group(2)}", match.group(3)))
if not packages:
    sys.exit("No dependencies found in " + deps_file + ": the Maven list failed or its format changed.")

ignored = set()
try:
    with open(ignore_file) as handle:
        ignored = {line.split("#")[0].strip() for line in handle if line.split("#")[0].strip()}
except FileNotFoundError:
    pass

query = {"queries": [{"package": {"ecosystem": "Maven", "name": name}, "version": version} for name, version in packages]}
request = urllib.request.Request("https://api.osv.dev/v1/querybatch", data=json.dumps(query).encode(), headers={"Content-Type": "application/json"})
with urllib.request.urlopen(request, timeout=60) as response:
    results = json.load(response)["results"]

found = []
for (name, version), result in zip(packages, results):
    ids = [v["id"] for v in result.get("vulns", []) if v["id"] not in ignored]
    if ids:
        found.append((name, version, ids))

print(f"Checked {len(packages)} runtime dependencies against OSV; {len(found)} with an advisory ({len(ignored)} advisory ids ignored).")
for name, version, ids in found:
    print(f"::error title=Vulnerable dependency::{name} {version}: " + ", ".join(f"{i} (https://osv.dev/{i})" for i in ids))
sys.exit(1 if found else 0)
