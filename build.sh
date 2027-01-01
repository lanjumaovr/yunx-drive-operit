#!/usr/bin/env bash
# SPDX-License-Identifier: AGPL-3.0-only
cd "$(dirname "$0")" || exit 1
export TMPDIR="$PWD/.work"
mkdir -p .work/build assets || exit 1
# 2026-12-31: accept a pinned local compiler or the system tsc.
if [ -x node_modules/.bin/tsc ]; then TSC=node_modules/.bin/tsc; else TSC=tsc; fi
"$TSC" -p . --pretty false || exit 1
python3 make-logo.py || exit 1
# 1.1.0: the browser uses the WebKit implementation already shipped with the host.
mkdir -p .work/archivetest || exit 1
javac --release 8 -d .work/archivetest native/Portable.java tests/PortableTest.java || exit 1
java -cp .work/archivetest app.operit.yunx.login.PortableTest || exit 1
javac --release 17 -d .work/archivetest native/SessionReset.java tests/SessionResetTest.java || exit 1
java -cp .work/archivetest app.operit.yunx.login.SessionResetTest || exit 1
# Exercise the download engine against in-process HTTP responses, without the network.
T=$(mktemp -d .work/build/engine-test.XXXXXX) || exit 1
javac --release 17 -encoding UTF-8 -d "$T" native/Engine.java tests/EngineRegression.java tests/engine/android/content/Context.java tests/engine/app/operit/yunx/v1/Downloads.java &&
java -Djava.io.tmpdir="$TMPDIR" -cp "$T" app.operit.yunx.v1.EngineRegression || exit 1
if [ -f .work/r8.jar ] && [ -f .work/ui/android.jar ] && [ -f .work/ui/webkit.jar ] && [ -f .work/ui/activity.jar ]; then
  sha256sum -c - <<'SUMS' || exit 1
58366f77067207c39a17d469de7b05701d2877212a9c55201bcb0af43e59e903  .work/r8.jar
d20853d289a5161d9cf1c1268d7923076487d4fa68c970b0733e2d5a0ccfc3c5  .work/ui/android.jar
b03291b19348fdb4e7c5a97b316a19d71a583f45e68fd2b9ea2ea0a867e25cad  .work/ui/webkit.jar
376bd08f448ef00c4c1fdc545d69c421aa0f536c5fa8c5caba8b318ed76d39b5  .work/ui/activity.jar
SUMS
  C=$(mktemp -d .work/build/rel.XXXXXX) || exit 1
  javac -proc:none --release 8 -encoding UTF-8 -cp .work/ui/android.jar:.work/ui/webkit.jar:.work/ui/activity.jar -d "$C" native/*.java &&
  java -Xmx512m -Djava.io.tmpdir="$TMPDIR" -cp .work/r8.jar com.android.tools.r8.D8 --min-api 26 --lib .work/ui/android.jar --classpath .work/ui/webkit.jar --classpath .work/ui/activity.jar --output "$C" "$C"/app/operit/yunx/*/*.class &&
  cp "$C/classes.dex" assets/drive.dex || exit 1
else
  if [ "${1:-}" = '--rebuild-dex' ] || [ ! -s assets/drive.dex ]; then
    echo 'DEX build inputs missing. Run: python3 fetch-build-deps.py' >&2
    exit 1
  fi
  echo 'Using bundled DEX; see README to rebuild it.'
fi
node tests/run.cjs || exit 1
if [ -f pack.py ]; then python3 pack.py; fi
