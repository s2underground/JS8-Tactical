#!/usr/bin/env python3
"""Keeps personal data out of the repository and its pull requests.

The project is public, and a callsign is a name and a home address (the FCC database is public).
A real callsign in a test, or a real log line, tells anyone who reads the code which stations the
developer's radio hears and when, which points back to where the radio is. So this check fails on:

  * callsigns that aren't on the reviewed list of placeholders (scripts/privacy-allowlist.txt),
  * device log lines copied from a real report (logcat timestamps; synthetic ones use 01-01),
  * links to AI chat sessions.

Use placeholders from the allowlist (N0CALL, K1ABC, W1AW and the app's demo stations) in code,
tests, commit messages and pull requests. Add a new placeholder to the allowlist only if it was
made up for the purpose, never one copied from a real report or screenshot.

  scripts/privacy-check.py                 check the tracked files the project writes itself
  scripts/privacy-check.py --text FILE...  check text (a pull request body, commit messages)
"""
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent
ALLOWLIST = ROOT / "scripts" / "privacy-allowlist.txt"

# The project's own code and docs. The upstream JS8Call sources, the core submodule, vendored
# libraries and their credits (K1JT, KN4CRD, ...) are someone else's and stay as they are.
OWN = ("android/app/", "android/llm/", "android/sdr/", "android/voacap/", "adapters/", "scripts/",
       "docs/", "tools/fuzz/", "tools/osv/", ".github/", "README.md", "SECURITY.md", "CONTRIBUTING.md")
SKIP_SUFFIX = (".png", ".jpg", ".jpeg", ".webp", ".gif", ".bin", ".jar", ".so", ".ttf", ".otf", ".gz",
               ".geojson", ".pdf", ".ico", ".wav", ".pbf", ".keystore", ".jks")
SKIP_FILES = {"scripts/privacy-allowlist.txt", "docs/UPSTREAM-JS8ANDROID-README.md"}

# A callsign: 1-2 letters (or digit+letter, letter+digit), a digit, then 1-4 letters. Not a
# colour (#E4DCFF) or part of a longer word or number.
CALLSIGN = re.compile(r"(?<![A-Za-z0-9#_])(?:[A-Z]{1,2}|[0-9][A-Z]|[A-Z][0-9])[0-9][A-Z]{1,4}(?![A-Za-z0-9_])")
# A logcat line: "MM-DD hh:mm:ss.mmm D/Tag: ...". Made-up ones in tests are dated 01-01.
LOGCAT = re.compile(r"\b(\d\d-\d\d) \d\d:\d\d:\d\d\.\d{3}\s+(?:\d+\s+\d+\s+)?[VDIWEF][/ ]")
SESSION = re.compile(r"claude\.ai/(?:code|chat|share)/|\bsession_0[0-9A-Za-z]{10,}")


def allowed():
    words = set()
    for line in ALLOWLIST.read_text(encoding="utf-8").splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            words.update(line.split())
    return words


def check(name, text, ok):
    problems = []
    for n, line in enumerate(text.splitlines(), 1):
        for m in CALLSIGN.finditer(line):
            if m.group(0) not in ok:
                # Not the callsign itself: this output lands in public CI logs.
                problems.append(f"{name}:{n}: a callsign that isn't a listed placeholder")
        for m in LOGCAT.finditer(line):
            if m.group(1) != "01-01":
                problems.append(f"{name}:{n}: a device log line from a real report (date it 01-01 if made up)")
        if SESSION.search(line):
            problems.append(f"{name}:{n}: a link to an AI chat session")
    return problems


def own_files():
    out = subprocess.run(["git", "ls-files"], cwd=ROOT, capture_output=True, text=True, check=True).stdout
    for f in out.splitlines():
        if f.startswith(OWN) and not f.endswith(SKIP_SUFFIX) and f not in SKIP_FILES:
            yield f


def main(argv):
    ok = allowed()
    problems = []
    if argv[:1] == ["--text"]:
        for f in argv[1:]:
            problems += check(f, pathlib.Path(f).read_text(encoding="utf-8", errors="replace"), ok)
    else:
        for f in own_files():
            path = ROOT / f
            if path.is_file():
                data = path.read_bytes()
                if b"\0" in data[:8192]:
                    continue  # binary
                problems += check(f, data.decode("utf-8", errors="replace"), ok)
    for p in problems:
        print(p)
    if problems:
        print(f"\n{len(problems)} privacy problem(s). See scripts/privacy-check.py for why and what to use instead.")
        return 1
    print("privacy check: clean")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
