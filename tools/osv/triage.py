#!/usr/bin/env python3
"""Sort OSV-Scanner findings into "in the shipped APK" and "build tools only".

Usage: triage.py osv.json sbom.cdx.json [osv-scanner.toml]

The SBOM (published with every APK) lists the Maven components inside the app; anything else
OSV finds in android/gradle/verification-metadata.xml is part of the build tooling (Android Gradle
Plugin, lint, Kotlin compiler, ...), which never ships. Prints a Markdown report.

Exits 1, so the scheduled run fails and GitHub emails the maintainer, when:
  - a shipped component has a known vulnerability, or
  - a build-tooling package has a finding that nobody has reviewed: it has no exception in the
    OSV-Scanner config (third argument), or its exception has expired.
A build-tooling finding used to be only listed in the run summary, where nobody saw it.
"""
import datetime
import json
import sys
import tomllib


def reviewed_packages(path, today):
    """Package names with a build-tooling exception that hasn't expired."""
    if not path:
        return set()
    with open(path, "rb") as f:
        config = tomllib.load(f)
    names = set()
    for o in config.get("PackageOverrides", []):
        until = o.get("effectiveUntil")
        if isinstance(until, datetime.datetime):
            until = until.date()
        if until is None or until >= today:
            names.add(o.get("name"))
    return names


def main():
    osv = json.load(open(sys.argv[1], encoding="utf-8"))
    sbom = json.load(open(sys.argv[2], encoding="utf-8"))
    shipped = set()
    for c in sbom.get("components", []):
        purl = c.get("purl", "")
        if purl.startswith("pkg:maven/"):
            group, rest = purl[len("pkg:maven/"):].split("/", 1)
            name = rest.split("@", 1)[0]
            shipped.add(f"{group}:{name}")

    rows = []
    for result in osv.get("results", []):
        source = result.get("source", {}).get("path", "")
        for p in result.get("packages", []):
            pkg = p.get("package", {})
            name, version = pkg.get("name", "?"), pkg.get("version", "?")
            ids = sorted({v.get("id") for v in p.get("vulnerabilities", [])})
            sev = sorted({str((v.get("database_specific") or {}).get("severity", "?")) for v in p.get("vulnerabilities", [])})
            rows.append((name in shipped, name, version, ids, sev, source))

    ship = [r for r in rows if r[0]]
    build = [r for r in rows if not r[0]]
    reviewed = reviewed_packages(sys.argv[3] if len(sys.argv) > 3 else None, datetime.date.today())
    unreviewed = [r for r in build if r[1] not in reviewed]
    n = lambda rs: sum(len(r[3]) for r in rs)
    print("### OSV-Scanner triage\n")
    print(f"Shipped in the APK: **{len(ship)} package(s), {n(ship)} advisories**  ")
    print(f"Build tooling only: {len(build)} package(s), {n(build)} advisories  ")
    print(f"Build tooling, not yet reviewed: **{len(unreviewed)} package(s), {n(unreviewed)} advisories**\n")
    if unreviewed:
        print("Review each one: update the dependency, or add a dated exception with a reason to "
              "android/gradle/osv-scanner.toml.\n")
    for title, rs in (("In the shipped APK", ship), ("Build tooling, not yet reviewed", unreviewed),
                      ("Build tooling only", build)):
        if not rs:
            continue
        print(f"#### {title}\n")
        print("| Package | Version | Severity | Advisories | Found in |")
        print("|---|---|---|---|---|")
        for _, name, version, ids, sev, source in sorted(rs, key=lambda r: r[1]):
            print(f"| `{name}` | {version} | {', '.join(sev)} | {' '.join(ids)} | {source.split('/JS8-Tactical/')[-1]} |")
        print()
    return 1 if ship or unreviewed else 0


if __name__ == "__main__":
    sys.exit(main())
