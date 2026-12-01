#!/usr/bin/env python3
"""Prints every failed test of target/surefire-reports as a GitHub annotation, so a failed build says what failed without opening the log."""
import glob
import re

shown = 0
for path in sorted(glob.glob("target/surefire-reports/*.txt")):
    lines = open(path, errors="replace").read().splitlines()
    for index, line in enumerate(lines):
        match = re.match(r"^(\S+) -- Time elapsed: .* <<< (FAILURE|ERROR)!", line)
        if match:
            detail = " ".join(part.strip() for part in lines[index + 1:index + 6] if part.strip() and not part.strip().startswith("at "))
            print(f"::error title=Test failed::{match.group(1)}: " + detail[:350].replace("%", "%25").replace("\n", " "))
            shown += 1
if shown == 0:
    print("No failed test in target/surefire-reports (the build failed before or after running tests: see the log).")
