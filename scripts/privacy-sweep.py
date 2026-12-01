#!/usr/bin/env python3
"""Runs the privacy check (scripts/privacy-check.py) over the project's recent conversation on
GitHub: issues and pull requests (title and description), their comments, review comments and
reviews, and every release's notes. The workflow also checks each of these as it is posted; this
weekly sweep catches anything posted while the check was broken or changed.

Prints where a problem is (issue #12, comment 345...), never the text. Needs the gh CLI and a
read-only token (GH_TOKEN) for the repository in GITHUB_REPOSITORY.

  privacy-sweep.py [--days N]    items updated in the last N days (default 8); releases: all
"""
import datetime
import importlib.util
import json
import os
import pathlib
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("privacy_check", HERE / "privacy-check.py")
pc = importlib.util.module_from_spec(spec)
spec.loader.exec_module(pc)


def api(path):
    out = subprocess.run(["gh", "api", "--paginate", path, "--jq", ".[] | tojson"],
                         capture_output=True, text=True, check=True).stdout
    return [json.loads(line) for line in out.splitlines() if line.strip()]


# Dependabot's pull requests quote other projects' release notes (version numbers like 18.0.1.1).
THIRD_PARTY_AUTHORS = {"dependabot[bot]"}


def author(item):
    return (item.get("user") or {}).get("login")


def items(repo, since):
    for i in api(f"repos/{repo}/issues?state=all&per_page=100&since={since}"):
        if author(i) in THIRD_PARTY_AUTHORS:
            continue
        kind = "PR" if "pull_request" in i else "issue"
        yield f"{kind} #{i['number']}", f"{i.get('title') or ''}\n\n{i.get('body') or ''}"
        if kind == "PR":
            for r in api(f"repos/{repo}/pulls/{i['number']}/reviews?per_page=100"):
                yield f"PR #{i['number']} review {r['id']}", r.get("body") or ""
    for c in api(f"repos/{repo}/issues/comments?per_page=100&since={since}"):
        if author(c) not in THIRD_PARTY_AUTHORS:
            yield f"#{c['issue_url'].rsplit('/', 1)[-1]} comment {c['id']}", c.get("body") or ""
    for c in api(f"repos/{repo}/pulls/comments?per_page=100&since={since}"):
        yield f"PR #{c['pull_request_url'].rsplit('/', 1)[-1]} review comment {c['id']}", c.get("body") or ""
    for r in api(f"repos/{repo}/releases?per_page=100"):
        yield f"release {r['tag_name']}", f"{r.get('name') or ''}\n\n{r.get('body') or ''}"


def main(argv):
    days = int(argv[argv.index("--days") + 1]) if "--days" in argv else 8
    since = (datetime.datetime.now(datetime.timezone.utc) - datetime.timedelta(days=days)).strftime("%Y-%m-%dT%H:%M:%SZ")
    ok = pc.read_words(pc.ALLOWLIST)
    problems, count = [], 0
    for name, text in items(os.environ["GITHUB_REPOSITORY"], since):
        count += 1
        problems += pc.check(name, text, ok)
    for p in problems:
        print(p)
    if problems:
        print(f"\n{len(problems)} privacy problem(s) in {count} items. Edit or hide them on GitHub; "
              "an edited item keeps its old text in the edit history, which the author or a maintainer can delete.")
        return 1
    print(f"privacy sweep: {count} items clean")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
