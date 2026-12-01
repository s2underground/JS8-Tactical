#!/usr/bin/env python3
"""Checks a regenerated Gradle verification file against the one on master.

The Dependency checksums workflow commits the file a pull request's build wrote. That build runs
the pull request's code, so the file is only accepted if it adds checksums for new artifacts and
changes nothing else (audit S2, Dec 1):

  - <configuration> is unchanged (verify-metadata, verify-signatures, trusted artifacts and keys);
  - every artifact already listed keeps exactly the checksums it had;
  - nothing is removed;
  - nothing but <configuration> and <components> sits at the top level.

Usage: check-verification-metadata.py BASE.xml NEW.xml   (exit 1 and one line per problem)
"""
import sys
import xml.etree.ElementTree as ET

NS = "{https://schema.gradle.org/dependency-verification}"


def _local(tag):
    return tag.split("}", 1)[-1]


def _canonical(elem):
    """The element as a comparable value: tag, sorted attributes, text, children in order."""
    return (
        _local(elem.tag),
        tuple(sorted(elem.attrib.items())),
        (elem.text or "").strip(),
        tuple(_canonical(c) for c in elem),
    )


def _artifacts(root):
    """{(group, name, version, artifact): frozenset of (hash kind, value)}"""
    out = {}
    comps = root.find(NS + "components")
    if comps is None:
        return out
    for c in comps:
        if _local(c.tag) != "component":
            continue
        key = (c.get("group"), c.get("name"), c.get("version"))
        for a in c:
            if _local(a.tag) != "artifact":
                continue
            hashes = []
            for h in a.iter():
                if h is a:
                    continue
                if h.get("value") is not None:
                    hashes.append((_local(h.tag), h.get("value")))
            out[key + (a.get("name"),)] = frozenset(hashes)
    return out


def check(base_text, new_text):
    problems = []
    base = ET.fromstring(base_text)
    new = ET.fromstring(new_text)
    if _local(new.tag) != "verification-metadata":
        return [f"root is <{_local(new.tag)}>, not <verification-metadata>"]
    allowed = {"configuration", "components"}
    for child in new:
        if _local(child.tag) not in allowed:
            problems.append(f"unexpected top-level <{_local(child.tag)}>")
    bc, nc = base.find(NS + "configuration"), new.find(NS + "configuration")
    if (bc is None) != (nc is None) or (bc is not None and _canonical(bc) != _canonical(nc)):
        problems.append("<configuration> changed (verification settings, trusted artifacts or keys)")
    ba, na = _artifacts(base), _artifacts(new)
    for key, hashes in ba.items():
        label = ":".join(k or "" for k in key)
        if key not in na:
            problems.append(f"removed: {label}")
        elif na[key] != hashes:
            problems.append(f"checksum changed: {label}")
    return problems


def main(argv):
    if len(argv) != 3:
        print(__doc__.strip().splitlines()[-1], file=sys.stderr)
        return 2
    with open(argv[1], encoding="utf-8") as f:
        base_text = f.read()
    with open(argv[2], encoding="utf-8") as f:
        new_text = f.read()
    problems = check(base_text, new_text)
    for p in problems:
        print(p)
    added = len(_artifacts(ET.fromstring(new_text))) - len(_artifacts(ET.fromstring(base_text)))
    print(f"{'REJECTED' if problems else 'ok'}: {added} artifact(s) added, {len(problems)} problem(s)")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
