#!/usr/bin/env bash
# Replays the open findings F1 and F2 against the real Tracer classes on the desktop JVM.
# Needs the FTC SDK classes that "./gradlew --offline extractFtcSdk" puts under build/aar-classes.
# Exit 0 when both findings reproduce, 1 otherwise.
set -eu

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
SDK="$REPO/build/aar-classes/ftc-sdk-12.0.0"
if [ ! -d "$SDK" ]; then
  echo "Missing $SDK. Run: ./gradlew --offline --no-daemon extractFtcSdk"
  exit 1
fi
ANDROID="$(find "${GRADLE_USER_HOME:-$HOME/.gradle}/caches/modules-2/files-2.1/com.google.android/android/4.1.1.4" -name 'android-4.1.1.4.jar' | head -1)"
if [ -z "$ANDROID" ]; then
  echo "Missing android-4.1.1.4.jar in the Gradle cache. Run ./gradlew --offline --no-daemon compileJava once."
  exit 1
fi

OUT="$(mktemp -d "${TMPDIR:-/tmp}/run-lifecycle-replay.XXXXXX")"
trap 'rm -rf "$OUT"' EXIT
CP="$(ls "$SDK"/*.jar | tr '\n' ':')$ANDROID"
T="$REPO/src/test/java"
javac -nowarn -d "$OUT" -cp "$CP" \
  $(find "$REPO/src/main/java" -name '*.java') \
  $(find "$T/android" "$T/com" -name '*.java') \
  "$T/org/ftcagentkit/tracer/Harness.java" "$T/org/ftcagentkit/tracer/FakeHub.java" \
  "$T/org/ftcagentkit/tracer/TraceFile.java" "$HERE/replay/Replay.java" 2>&1 | grep -v '^Note:' || true
java -cp "$OUT:$CP" org.ftcagentkit.tracer.Replay
