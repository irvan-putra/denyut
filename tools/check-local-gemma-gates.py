#!/usr/bin/env python3
"""Fail CI if either local-model activation gate is changed from its recorded state."""

import re
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
gemma = (
    ROOT / "android/app/src/main/java/com/vanipy/denyut/LocalGemma.java"
).read_text()
work = (
    ROOT / "android/app/src/main/java/com/vanipy/denyut/LocalModelWork.java"
).read_text()
checks = {
    "LocalGemma activation gate": (
        gemma,
        r"private\s+static\s+final\s+boolean\s+ACTIVATION_REVIEWED\s*=\s*true\s*;",
    ),
    "LocalModelWork activation gate": (
        work,
        r"public\s+static\s+boolean\s+activationAllowed\s*\(\s*\)\s*\{\s*return\s+true\s*;\s*\}",
    ),
    # The test stand-in may open the gate for a unit test, but with none installed the answer has
    # to be the literal gate above: the fallback is the invariant, not the seam.
    "LocalModelWork falls back to the literal gate": (
        work,
        r"return\s+replacement\s*!=\s*null\s*\?\s*replacement\s*:\s*activationAllowed\s*\(\s*\)",
    ),
}
for name, (source, pattern) in checks.items():
    if not re.search(pattern, source):
        raise SystemExit(f"FAIL: {name} is missing or not at its recorded value")
    print(f"PASS: {name} is at its recorded value")
