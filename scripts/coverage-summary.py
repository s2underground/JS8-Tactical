#!/usr/bin/env python3
"""Prints unit-test line coverage from a JaCoCo XML report as a Markdown table.

Usage: scripts/coverage-summary.py android/app/build/reports/coverage/test/debug/report.xml

Generated code (view binding, Room, BuildConfig) is left out. The screens (ui.*) are listed on
their own line; they're unit-tested with Robolectric. "All" is the figure the OpenSSF Silver
criterion (80% statement coverage) is measured against. The last table lists the source files
with the most lines not covered, to show where tests would count most.
"""
import sys
import xml.etree.ElementTree as ET

GENERATED = (".databinding", "_Impl", "BuildConfig", "/R$", "/R.")


def line_counter(el):
    for c in el.findall("counter"):
        if c.get("type") == "LINE":
            return int(c.get("covered")), int(c.get("missed"))
    return 0, 0


def main(path):
    root = ET.parse(path).getroot()
    packages = {}
    files = {}
    for pkg in root.findall("package"):
        name = pkg.get("name").replace("/", ".")
        if name.endswith(".databinding"):
            continue
        cov = mis = 0
        for cls in pkg.findall("class"):
            if any(g in cls.get("name") for g in GENERATED):
                continue
            c, m = line_counter(cls)
            cov += c
            mis += m
            # Inner and lambda classes count toward their source file.
            src = cls.get("sourcefilename") or cls.get("name").rsplit("/", 1)[-1].split("$")[0]
            fc, fm = files.get((name, src), (0, 0))
            files[(name, src)] = (fc + c, fm + m)
        if cov + mis:
            packages[name] = (cov, mis)

    def pct(c, m):
        return 100.0 * c / (c + m) if c + m else 0.0

    def total(names):
        c = sum(packages[n][0] for n in names)
        m = sum(packages[n][1] for n in names)
        return c, m

    ui = [n for n in packages if ".ui" in n]
    logic = [n for n in packages if n not in ui]
    lc, lm = total(logic)
    uc, um = total(ui)
    ac, am = total(packages)

    print("### Unit-test line coverage")
    print()
    print("| Scope | Lines covered | Coverage |")
    print("|---|---:|---:|")
    print(f"| App logic (everything outside ui.*) | {lc} / {lc + lm} | **{pct(lc, lm):.1f}%** |")
    print(f"| Screens (ui.*) | {uc} / {uc + um} | {pct(uc, um):.1f}% |")
    print(f"| All | {ac} / {ac + am} | {pct(ac, am):.1f}% |")
    print()
    print("<details><summary>By package</summary>")
    print()
    print("| Package | Lines covered | Coverage |")
    print("|---|---:|---:|")
    for n in sorted(packages):
        c, m = packages[n]
        print(f"| {n} | {c} / {c + m} | {pct(c, m):.1f}% |")
    print()
    print("</details>")
    print()
    print("<details><summary>Files with the most lines not covered</summary>")
    print()
    print("| File | Not covered | Coverage |")
    print("|---|---:|---:|")
    top = sorted(files.items(), key=lambda kv: -kv[1][1])[:40]
    for (n, src), (c, m) in top:
        print(f"| {n}.{src} | {m} | {pct(c, m):.1f}% |")
    print()
    print("</details>")
    print()
    print("<details><summary>Lines not covered in the top 30 files</summary>")
    print()
    for (n, src), _ in top[:30]:
        print(f"- {n}.{src}: {', '.join(missed_ranges(root, n, src))}")
    print()
    print("</details>")


def missed_ranges(root, package, source):
    """Line numbers with instructions none of which ran, as ranges ("120-135")."""
    for pkg in root.findall("package"):
        if pkg.get("name").replace("/", ".") != package:
            continue
        for sf in pkg.findall("sourcefile"):
            if sf.get("name") != source:
                continue
            lines = sorted(int(l.get("nr")) for l in sf.findall("line")
                           if int(l.get("mi", 0)) > 0 and int(l.get("ci", 0)) == 0)
            out, start, prev = [], None, None
            for nr in lines:
                if start is None:
                    start = prev = nr
                elif nr == prev + 1:
                    prev = nr
                else:
                    out.append(f"{start}" if start == prev else f"{start}-{prev}")
                    start = prev = nr
            if start is not None:
                out.append(f"{start}" if start == prev else f"{start}-{prev}")
            return out
    return []


if __name__ == "__main__":
    main(sys.argv[1])
