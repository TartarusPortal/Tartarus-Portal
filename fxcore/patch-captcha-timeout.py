#!/usr/bin/env python3
"""Extend fxcore's Fastly CAPTCHA human-wait budgets (CI patch).

Upstream v1.0.24 caps one challenge solve at 60s INCLUDING the time
waiting for the person to type the CAPTCHA (fastlySolveTimeout), and
total 406 recovery at 90s (fxaChallengeBudget). Phone evidence
2026-12-13: captcha emitted, timed out unseen 60s later. Give the
person 240s to type and 300s total recovery. Exact-count assertions:
fails loudly if upstream changes.
"""
import pathlib
import sys

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "fx-src/core")

edits = [
    ("internal/fxa/challenge.go",
     "fastlySolveTimeout = 60 * time.Second",
     "fastlySolveTimeout = 240 * time.Second"),
    ("internal/fxa/fxa.go",
     "fxaChallengeBudget = 90 * time.Second",
     "fxaChallengeBudget = 300 * time.Second"),
]
for rel, old, new in edits:
    path = root / rel
    text = path.read_text()
    count = text.count(old)
    assert count == 1, f"{rel}: expected 1 occurrence of {old!r}, found {count}"
    path.write_text(text.replace(old, new))
    print(f"patched {rel}: {old} -> {new}")
print("fxcore captcha timeout patch ok")
