#!/usr/bin/env python3
"""Compares two APKs built from the same source, entry by entry (reproducible-build check).

  scripts/compare-apks.py A.apk B.apk [--summary FILE]

Signing files (META-INF/*.SF, *.RSA, *.EC, *.DSA, MANIFEST.MF) are left out: the two builds are
unsigned, and a signature never matches across keys anyway. For each entry that differs it says
how (size, and for native libraries which strings differ, which usually names the cause: a build
path, a date). Exit status 0 when every entry matches, 1 otherwise.
"""
import hashlib
import re
import sys
import zipfile

SIGNING = re.compile(r"^META-INF/([^/]+\.(SF|RSA|EC|DSA)|MANIFEST\.MF)$")


def entries(path):
    with zipfile.ZipFile(path) as z:
        return {i.filename: (i, z.read(i.filename)) for i in z.infolist() if not SIGNING.match(i.filename)}


def strings_of(data):
    return set(m.group(0).decode("latin-1") for m in re.finditer(rb"[\x20-\x7e]{8,}", data))


def explain(name, a, b):
    lines = [f"- `{name}`: {len(a)} vs {len(b)} bytes"]
    if name.endswith(".so") or name.endswith(".dex") or name.endswith(".arsc"):
        only_a = sorted(strings_of(a) - strings_of(b))[:6]
        only_b = sorted(strings_of(b) - strings_of(a))[:6]
        for s in only_a:
            lines.append(f"  - only in A: `{s[:120]}`")
        for s in only_b:
            lines.append(f"  - only in B: `{s[:120]}`")
        if not only_a and not only_b:
            first = next((i for i, (x, y) in enumerate(zip(a, b)) if x != y), min(len(a), len(b)))
            lines.append(f"  - same strings; first different byte at offset {first}")
    return lines


def main(argv):
    if len(argv) < 2:
        print(__doc__)
        return 2
    summary = None
    if "--summary" in argv:
        i = argv.index("--summary")
        summary = argv[i + 1]
        argv = argv[:i] + argv[i + 2:]
    ea, eb = entries(argv[0]), entries(argv[1])
    out = []
    only_a = sorted(set(ea) - set(eb))
    only_b = sorted(set(eb) - set(ea))
    differ = sorted(n for n in set(ea) & set(eb) if ea[n][1] != eb[n][1])
    order_differs = [n for n in ea if n in eb] != [n for n in eb if n in ea]
    out.append(f"## Reproducible build check\n")
    out.append(f"{len(ea)} entries in A, {len(eb)} in B (signing files left out).\n")
    if not (only_a or only_b or differ or order_differs):
        digest = hashlib.sha256(b"".join(ea[n][1] for n in sorted(ea))).hexdigest()
        out.append(f"**Identical**: every entry matches (contents digest {digest[:16]}…).")
        ok = True
    else:
        ok = False
        if only_a:
            out.append("Only in A: " + ", ".join(f"`{n}`" for n in only_a))
        if only_b:
            out.append("Only in B: " + ", ".join(f"`{n}`" for n in only_b))
        if order_differs:
            out.append("The entries are stored in a different order.")
        out.append(f"\n**{len(differ)} entries differ:**\n")
        for n in differ:
            out.extend(explain(n, ea[n][1], eb[n][1]))
    text = "\n".join(out) + "\n"
    print(text)
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(text)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
