#!/usr/bin/env python3
"""Keeps personal data out of the repository, its pull requests, issues and releases.

The project is public, and a callsign is a name and a home address (the FCC database is public).
A real callsign in a test, or a real log line, tells anyone who reads the code which stations the
developer's radio hears and when, which points back to where the radio is. So this check fails on:

  * callsigns that aren't on the reviewed list of placeholders (scripts/privacy-allowlist.txt),
  * locations finer than the 4-character grid the app sends on the air: 6- and 8-character grids,
    decimal latitude/longitude pairs, MGRS references of 100 m or finer,
  * public IP addresses and home-directory paths (they name a network or a person),
  * log lines copied from a real report: Android logcat lines, JS8Call ALL.TXT / DIRECTED.TXT lines,
  * links to AI chat sessions, and their trailers in commit messages.

Use placeholders in code, tests, commit messages and pull requests:
  callsigns   Q1ABC, Q2ABC ... (no country is issued a Q prefix, so these can never be a real
              station), or one of the older placeholders on the allowlist
  grids       a 4-character grid, or a 6-character one on the allowlist (FN31PR ...)
  addresses   192.0.2.x, 198.51.100.x, 203.0.113.x, 2001:db8:: (reserved for documentation)
  log lines   made-up logcat lines in tests and docs are dated 01-01; JS8Call lines 2000-01-01
Add a new placeholder to the allowlist only if it was made up for the purpose, never one copied
from a real report or screenshot. A pull request that adds anything but a Q-prefix callsign to the
allowlist, or a file to scripts/privacy-third-party.txt, fails until a maintainer reviews it and
adds the privacy-reviewed label.

The output names only where a problem is (file and line), never the data: CI logs are public.

  privacy-check.py                       check every tracked file except third-party code
  privacy-check.py --text FILE...        check text (a pull request body, commit messages, issues)
  privacy-check.py --diff BASE HEAD      check lines a change adds to third-party files
  privacy-check.py --lists BASE          check what a change adds to the allowlist and third-party list
"""
import ipaddress
import os
import pathlib
import re
import subprocess
import sys
import unicodedata

ROOT = pathlib.Path(__file__).resolve().parent.parent
ALLOWLIST = "scripts/privacy-allowlist.txt"
THIRD_PARTY_LIST = "scripts/privacy-third-party.txt"

# Someone else's code: vendored libraries, submodules, and upstream files listed in
# scripts/privacy-third-party.txt. Everything else in the repository is checked.
THIRD_PARTY_DIRS = ("android/libs/", "vendor/", "core/")
SKIP_SUFFIX = (".png", ".jpg", ".jpeg", ".webp", ".gif", ".bin", ".jar", ".so", ".ttf", ".otf", ".gz",
               ".geojson", ".pdf", ".ico", ".icns", ".wav", ".pbf", ".keystore", ".jks", ".svg")
# The dependency checksum file is generated, and its version numbers look like IP addresses.
SKIP_FILES = {ALLOWLIST, THIRD_PARTY_LIST, "android/gradle/verification-metadata.xml"}
# Where made-up logcat lines dated 01-01 are allowed: tests and docs. A real line re-dated 01-01
# elsewhere is still a real line.
FIXTURE_PATH = re.compile(r"(^|/)(test|tests|androidTest|docs)/|(^|/)test_[^/]*$|_test\.[a-z]+$|Test\.kt$")

# Zero-width and soft-hyphen characters that would split a callsign without changing how it reads.
INVISIBLE = re.compile("[\u00ad\u180e\u200b-\u200f\u202a-\u202e\u2060-\u2064\ufeff]")

# A callsign: a prefix (1-2 letters, a digit and 1-2 letters, or a letter and a digit), a digit,
# then 1-4 letters. Not a colour (#E4DCFF) or part of a longer word or number. An underscore is a
# boundary, so CALL_K1ABC is still caught.
CALLSIGN = re.compile(r"(?<![A-Za-z0-9#])(?:[A-Z]{1,2}|[0-9][A-Z]{1,2}|[A-Z][0-9])[0-9][A-Z]{1,4}(?![A-Za-z0-9])")
# No country is issued a Q prefix (it's reserved for Q-codes), so Q1ABC can never be a real station.
PLACEHOLDER = re.compile(r"Q[0-9][A-Z]{1,4}")
# A 6- or 8-character Maidenhead locator (a 4-character one is what the app sends on the air).
GRID = re.compile(r"(?<![A-Za-z0-9#])[A-Ra-r]{2}[0-9]{2}[A-Xa-x]{2}(?:[0-9]{2})?(?![A-Za-z0-9])")
# A decimal latitude, longitude pair to 4 or more places (about 10 m).
LATLON = re.compile(r"(?<![\w.])([-+]?\d{1,2}\.\d{4,})\s*[,;/ ]\s*([-+]?\d{1,3}\.\d{4,})(?![\w.])")
# An MGRS reference: zone, band, 100 km square, then easting and northing to 100 m or finer.
MGRS = re.compile(r"(?<![A-Za-z0-9])\d{1,2}[C-HJ-NP-X] ?[A-HJ-NP-Z]{2} ?"
                  r"(?:\d{6}|\d{8}|\d{10}|\d{3} \d{3}|\d{4} \d{4}|\d{5} \d{5})(?![A-Za-z0-9])")
IPV4 = re.compile(r"(?<![\w.:@-])\d{1,3}(?:\.\d{1,3}){3}(?![\w.]*\d)")
# A four-part version number (dependabot: "from 3.41.2.2 to 3.42.0.0") isn't an address.
VERSION_BEFORE = re.compile(r"(?:\bfrom|\bto|version|\bv|=)\s*[\"']?$", re.IGNORECASE)
IPV6 = re.compile(r"(?<![\w:.])[0-9A-Fa-f]{0,4}(?::[0-9A-Fa-f]{0,4}){2,7}(?![\w:])")
HOME = re.compile(r"(?:/home/|/Users/|\b[A-Za-z]:\\{1,2}Users\\{1,2})([A-Za-z0-9._-]+)")
GENERIC_USERS = {"runner", "user", "username", "you", "yourname", "name", "me", "example", "builder",
                 "ubuntu", "android", "root", "shared", "public", "default", "admin", "dev", "claude",
                 "js8call", "js8-build"}
# "MM-DD hh:mm:ss.mmm D/Tag: ..." (logcat), made-up ones dated 01-01.
LOGCAT = re.compile(r"\b(\d\d-\d\d) \d\d:\d\d:\d\d\.\d{3}\s+(?:\d+\s+\d+\s+)?[VDIWEF][/ ]")
# JS8Call's ALL.TXT ("2000-01-01 00:00:00 - (1500) - ...") and DIRECTED.TXT (tab-separated
# frequency after the time). Made-up ones are dated 2000-01-01.
JS8CALL_LOG = re.compile(r"\b(\d{4}-\d\d-\d\d)[ T]\d\d:\d\d:\d\d(?:\s+-\s+\(\d+\)|\t\d+\.\d+\t)")
AI_LINK = re.compile(
    r"claude\.ai/(?:code|chat|share|project)s?/|claude\.ai/\S*[?&]session"
    r"|\bsession_0[0-9A-Za-z]{10,}|\bClaude-Session\s*:"
    r"|chatgpt\.com/(?:share|c|g)/|chat\.openai\.com/(?:share|c)/"
    r"|gemini\.google\.com/(?:share|app)/|g\.co/gemini/share|aistudio\.google\.com/"
    r"|copilot\.microsoft\.com/shares?/|perplexity\.ai/search/|poe\.com/s/"
    r"|grok\.com/(?:share|chat)/|x\.com/i/grok|chat\.deepseek\.com/|chat\.mistral\.ai/",
    re.IGNORECASE)


def read_words(path):
    words = set()
    for line in (ROOT / path).read_text(encoding="utf-8").splitlines():
        line = line.split("#", 1)[0].strip()
        if line:
            words.update(line.split())
    return words


def normalize(text):
    """Fold look-alike characters (full-width letters, ligatures) to plain ones and drop invisible
    ones, so a callsign can't slip through by being typed differently."""
    return INVISIBLE.sub("", unicodedata.normalize("NFKC", text))


# Amateur HF bands in MHz: a pair of frequencies (7.0780, 14.0780) isn't a position.
BANDS_MHZ = ((1.8, 2.0), (3.5, 4.0), (5.25, 5.45), (7.0, 7.3), (10.1, 10.15), (14.0, 14.35),
             (18.068, 18.168), (21.0, 21.45), (24.89, 24.99), (28.0, 29.7), (50.0, 54.0))


def frequencies(*values):
    return all(any(lo <= abs(float(v)) <= hi for lo, hi in BANDS_MHZ) for v in values)


def global_address(text):
    try:
        addr = ipaddress.ip_address(text)
    except ValueError:
        return False
    return addr.is_global and not addr.is_multicast


def check(name, text, ok, fixtures=True):
    """Problems in text, as "name:line: what" with no data. fixtures: whether made-up logcat lines
    dated 01-01 are allowed here."""
    problems = []

    def report(n, what):
        problems.append(f"{name}:{n}: {what}")

    for n, line in enumerate(normalize(text).splitlines(), 1):
        if any(m.group(0) not in ok and not PLACEHOLDER.fullmatch(m.group(0)) for m in CALLSIGN.finditer(line)):
            report(n, "a callsign that isn't a listed placeholder (use Q1ABC-style ones)")
        if any(m.group(0).upper() not in ok for m in GRID.finditer(line)):
            report(n, "a grid locator finer than 4 characters")
        for m in LATLON.finditer(line):
            if (m.group(1) not in ok or m.group(2) not in ok) and not frequencies(m.group(1), m.group(2)):
                report(n, "a latitude/longitude")
                break
        for m in MGRS.finditer(line):
            if m.group(0).replace(" ", "") not in ok:
                report(n, "an MGRS reference")
                break
        if any(global_address(m.group(0)) and not VERSION_BEFORE.search(line[:m.start()])
               for m in IPV4.finditer(line)) or \
                any(sum(1 for g in m.group(0).split(":") if g) >= 3 and global_address(m.group(0))
                    for m in IPV6.finditer(line)):
            report(n, "a public IP address (use 192.0.2.x or 2001:db8::)")
        if any(m.group(1).lower() not in GENERIC_USERS and not m.group(1).startswith(("$", "%", "<"))
               for m in HOME.finditer(line)):
            report(n, "a path in someone's home directory")
        for m in LOGCAT.finditer(line):
            if not (fixtures and m.group(1) == "01-01"):
                report(n, "a device log line from a real report (made-up ones in tests are dated 01-01)")
                break
        for m in JS8CALL_LOG.finditer(line):
            if m.group(1) != "2000-01-01":
                report(n, "a JS8Call log line from a real report (date made-up ones 2000-01-01)")
                break
        if AI_LINK.search(line):
            report(n, "a link to an AI chat session")
    return problems


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=True).stdout


def third_party(path, listed):
    return path.startswith(THIRD_PARTY_DIRS) or path in listed


def skipped(path):
    return path.endswith(SKIP_SUFFIX) or path in SKIP_FILES


def text_of(data):
    return None if b"\0" in data[:8192] else data.decode("utf-8", errors="replace")


def check_tree(ok):
    listed = read_words(THIRD_PARTY_LIST)
    problems = []
    # Tracked files and new ones not yet added (so a local run sees them too), minus ignored ones.
    for f in git("ls-files", "--cached", "--others", "--exclude-standard").splitlines():
        path = ROOT / f
        if third_party(f, listed) or skipped(f) or not path.is_file() or path.is_symlink():
            continue
        text = text_of(path.read_bytes())
        if text is not None:
            problems += check(f, text, ok, fixtures=bool(FIXTURE_PATH.search(f)))
    return problems


def check_diff(ok, base, head):
    """Lines a change adds to third-party files, which the tree check skips."""
    listed = read_words(THIRD_PARTY_LIST)
    problems = []
    names = git("diff", "--name-only", "--diff-filter=AM", base, head).splitlines()
    for f in names:
        if not third_party(f, listed) or skipped(f):
            continue
        diff = git("diff", "-U0", "--no-color", base, head, "--", f)
        n = 0
        for line in diff.splitlines():
            hunk = re.match(r"@@ -\S+ \+(\d+)", line)
            if hunk:
                n = int(hunk.group(1))
            elif line.startswith("+") and not line.startswith("+++"):
                problems += [p.replace(f"{f}:1:", f"{f}:{n}:")
                             for p in check(f, line[1:], ok, fixtures=bool(FIXTURE_PATH.search(f)))]
                n += 1
    return problems



def words_at(rev, path):
    try:
        text = git("show", f"{rev}:{path}")
    except subprocess.CalledProcessError:
        return set()
    words = set()
    for line in text.splitlines():
        words.update(line.split("#", 1)[0].split())
    return words


def check_lists(base):
    """What a change adds to the allowlist or the third-party list. A Q-prefix callsign can never be
    a real station, so it needs no review; anything else does."""
    problems = []
    added = read_words(ALLOWLIST) - words_at(base, ALLOWLIST)
    if any(not PLACEHOLDER.fullmatch(w) for w in added):
        problems.append(f"{ALLOWLIST}: adds a placeholder that isn't Q-prefix; needs the privacy-reviewed label")
    if read_words(THIRD_PARTY_LIST) - words_at(base, THIRD_PARTY_LIST):
        problems.append(f"{THIRD_PARTY_LIST}: exempts another file; needs the privacy-reviewed label")
    return problems


def main(argv):
    ok = read_words(ALLOWLIST)
    if argv[:1] == ["--text"]:
        problems = []
        for f in argv[1:]:
            problems += check(os.path.basename(f), pathlib.Path(f).read_text(encoding="utf-8", errors="replace"), ok)
    elif argv[:1] == ["--diff"] and len(argv) == 3:
        problems = check_diff(ok, argv[1], argv[2])
    elif argv[:1] == ["--lists"] and len(argv) == 2:
        problems = check_lists(argv[1])
    elif not argv:
        problems = check_tree(ok)
    else:
        print(__doc__)
        return 2
    for p in problems:
        print(p)
    if problems:
        print(f"\n{len(problems)} privacy problem(s). See scripts/privacy-check.py for why and what to use instead.")
        return 1
    print("privacy check: clean")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
