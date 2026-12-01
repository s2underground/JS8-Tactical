#!/usr/bin/env python3
"""Compares two APKs built from the same source, entry by entry (reproducible-build check).

  scripts/compare-apks.py A.apk B.apk [--summary FILE] [--unstripped A_DIR B_DIR]

Signing files (META-INF/*.SF, *.RSA, *.EC, *.DSA, MANIFEST.MF) are left out: the two builds are
unsigned, and a signature never matches across keys anyway. For each entry that differs it says
how (size, and for native libraries which strings differ, which usually names the cause: a build
path, a date). A native library that differs only in its build ID has the cause in what was
stripped: with --unstripped (the two builds' lib/<abi>/*.so before stripping) it names the ELF
sections that differ and the strings in them. Exit status 0 when every entry matches, 1 otherwise.
"""
import hashlib
import os
import re
import struct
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


def sections(data):
    """{name: bytes} of an ELF file's sections that have contents, or {} if it isn't one."""
    if data[:4] != b"\x7fELF":
        return {}
    wide = data[4] == 2
    if wide:
        shoff, = struct.unpack_from("<Q", data, 0x28)
        shentsize, shnum, shstrndx = struct.unpack_from("<HHH", data, 0x3A)
    else:
        shoff, = struct.unpack_from("<I", data, 0x20)
        shentsize, shnum, shstrndx = struct.unpack_from("<HHH", data, 0x2E)
    heads = []
    for i in range(shnum):
        at = shoff + i * shentsize
        if wide:
            name, kind, _flags, _addr, off, size = struct.unpack_from("<IIQQQQ", data, at)
        else:
            name, kind, _flags, _addr, off, size = struct.unpack_from("<IIIIII", data, at)
        heads.append((name, kind, off, size))
    names = heads[shstrndx] if shstrndx < len(heads) else None
    out = {}
    for name, kind, off, size in heads:
        if kind == 8 or size == 0:  # SHT_NOBITS: nothing in the file
            continue
        label = f"#{len(out)}"
        if names:
            start = names[2] + name
            label = data[start:data.index(b"\0", start)].decode("latin-1") or label
        out[label] = data[off:off + size]
    return out


def explain_unstripped(name, dir_a, dir_b):
    """Which sections of the unstripped library differ, and the strings that differ in them."""
    rel = name[len("lib/"):]
    pa, pb = os.path.join(dir_a, rel), os.path.join(dir_b, rel)
    if not (os.path.exists(pa) and os.path.exists(pb)):
        return [f"  - unstripped: not found ({rel})"]
    with open(pa, "rb") as f:
        a = f.read()
    with open(pb, "rb") as f:
        b = f.read()
    if a == b:
        return ["  - unstripped: identical"]
    sa, sb = sections(a), sections(b)
    differ = [n for n in sa if n in sb and sa[n] != sb[n]] + sorted(set(sa) ^ set(sb))
    lines = [f"  - unstripped: sections that differ: {', '.join(f'`{n}`' for n in differ[:12])}"]
    for n in differ[:6]:
        only_a = sorted(strings_of(sa.get(n, b"")) - strings_of(sb.get(n, b"")))[:3]
        only_b = sorted(strings_of(sb.get(n, b"")) - strings_of(sa.get(n, b"")))[:3]
        for s in only_a:
            lines.append(f"    - `{n}` only in A: `{s[:120]}`")
        for s in only_b:
            lines.append(f"    - `{n}` only in B: `{s[:120]}`")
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
    unstripped = None
    if "--unstripped" in argv:
        i = argv.index("--unstripped")
        unstripped = (argv[i + 1], argv[i + 2])
        argv = argv[:i] + argv[i + 3:]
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
            if unstripped and n.startswith("lib/") and n.endswith(".so"):
                out.extend(explain_unstripped(n, *unstripped))
    text = "\n".join(out) + "\n"
    print(text)
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(text)
    return 0 if ok else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
