#!/usr/bin/env bash
# Kotlin style check (ktlint), as CI runs it. See CONTRIBUTING.md, "Coding standards".
#
#   scripts/ktlint.sh           check every Kotlin file the project writes itself
#   scripts/ktlint.sh --format  fix what can be fixed automatically, then check
#
# The style is set in .editorconfig (ktlint's android_studio style, 140 columns). ktlint comes
# from Maven Central at a pinned version and is checked against the SHA-256 below before use
# (the same jar is inside the GitHub release binary; both were compared when it was pinned).
# Upstream code (the core/ submodule) is never checked or changed.
set -euo pipefail
cd "$(dirname "$0")/.."

VERSION=1.8.0
SHA256=369ad2b789f95a011f807e1fcb690ccef80bd7cd014fd139e73ae82dcc0baeab
URL="https://repo1.maven.org/maven2/com/pinterest/ktlint/ktlint-cli/$VERSION/ktlint-cli-$VERSION-all.jar"
JAR="build/tools/ktlint-cli-$VERSION-all.jar"

if ! { [ -f "$JAR" ] && echo "$SHA256  $JAR" | sha256sum -c --quiet - >/dev/null 2>&1; }; then
  mkdir -p build/tools
  for attempt in 1 2 3; do
    curl -fsSL --retry 3 -o "$JAR.tmp" "$URL" && break
    sleep $((attempt * 10))
  done
  echo "$SHA256  $JAR.tmp" | sha256sum -c --quiet - || { echo "Checksum mismatch for $URL" >&2; rm -f "$JAR.tmp"; exit 1; }
  mv "$JAR.tmp" "$JAR"
fi

mapfile -t files < <(git ls-files --cached --others --exclude-standard '*.kt' '*.kts' | grep -v '^core/')
java -jar "$JAR" --relative "$@" "${files[@]}"
