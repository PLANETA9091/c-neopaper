#!/usr/bin/env bash
# Offline cim-paper-plugin build: compile the Paper plugin with plain javac
# against the paper-api 26.3 jar (+ gson + joml from Paper's libraries — the
# SAME artifacts the server runtime provides, so the plugin never bundles or
# shades them). The Maven path
# stays the CI reference for the same runtime payload.
#
# Usage: build-paper-plugin-offline.sh [outJar]
# 14-e311 the artifacts layout that WORKS for paper 26.3: paper-api jar at
# $CIM_ARTIFACTS/paper-api-26.3-stable.jar + $CIM_ARTIFACTS/paper263/libraries/
# carrying the SERVER jar's own bundled libraries (unzip the paper server jar's
# META-INF/libraries — adventure 5.2.0, gson 2.14.0, netty 4.2.x, guava 33.x,
# joml 1.10.x) PLUS the two pomm-only members brigadier 1.3.11 (the ONLY
# version carrying SuggestionsBuilder#getRemainingLowerCase — the bundled
# server libraries do NOT include brigadier at all),
# plus annotations.jar / bungee-chat.jar at the artifacts root.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
A="${CIM_ARTIFACTS:-/tmp/my-project/artifacts}"
OUT_JAR="${1:-$ROOT/paper-plugin/build/offline/cim-paper-plugin.jar}"

PAPER_API="$A/paper-api-26.3-stable.jar"
GSON="$(find "$A/paper263/libraries" -name 'gson-2*.jar' | head -1)"
JOML="$(find "$A/paper263/libraries" -name 'joml-1*.jar' | head -1)"
NETTY="$(find "$A/paper263/libraries" -name 'netty-transport-classes-4*.jar' -o -name 'netty-common-4*.jar' | head -1)"
NETTY2="$(find "$A/paper263/libraries" -name 'netty-transport-4*.jar' | head -1)"
ADV="$(find "$A/paper263/libraries" -name 'adventure-api-*.jar' | head -1)"
ADVKEY="$(find "$A/paper263/libraries" -name 'adventure-key-*.jar' | head -1)"
# Adventure API also needs examination-api and examination-string.
EXAM="$(find "$A/paper263/libraries" -name 'examination-api-*.jar' | head -1)"
EXAMS="$(find "$A/paper263/libraries" -name 'examination-string-*.jar' | head -1)"
ANN="$A/annotations.jar"
BUNGEE="$A/bungee-chat.jar"
GUAVA="$(find "$A/paper263/libraries" -name 'guava-3*.jar' | head -1)"
# 14-e267: brigadier rides paper-api's pom (provided) — NativeModCommands
# imports it; the offline build mirrors the Maven classpath
BRIG="$(find "$A/paper263/libraries" -name 'brigadier-*.jar' | head -1)"
[ -f "$PAPER_API" ] || { echo "ERROR: paper-api jar missing: $PAPER_API"; exit 2; }
for f in "$GSON" "$JOML" "$NETTY" "$NETTY2" "$ADV" "$ADVKEY" "$ANN" "$BUNGEE" "$GUAVA" "$BRIG" "$EXAM" "$EXAMS"; do
  [ -n "$f" ] && [ -f "$f" ] || { echo "ERROR: dependency jar missing ($f)"; exit 2; }
done

SRC="$ROOT/paper-plugin/src/main/java"
RES="$ROOT/paper-plugin/src/main/resources"
BUILD="$ROOT/paper-plugin/build/offline/classes"
rm -rf "$BUILD"
mkdir -p "$BUILD"

CP="$PAPER_API:$GSON:$JOML:$NETTY:$NETTY2:$ADV:$ADVKEY:$ANN:$BUNGEE:$GUAVA:$BRIG:$EXAM:$EXAMS"
echo "=== javac cim-paper-plugin (offline) ==="
# JDK 25 reads Paper's v69 API, while plugin bytecode follows the Java 21
# repository contract, exactly as in the Maven build.
JAVAC_BIN="${CIM_JAVAC:-$A/jdk25/bin/javac}"
# 14-e311: the jar tool = the SAME JDK's bin dir as javac (CIM_JDK bin),
# never the javac binary itself — the pre-311 line reused CIM_JAVAC here,
# which called javac with --create when the variable pointed at javac.
JDK_BIN="$(dirname "$JAVAC_BIN")"
"$JAVAC_BIN" --release 21 -nowarn -cp "$CP" -d "$BUILD" $(find "$SRC" -name '*.java')


echo "=== jar ==="
mkdir -p "$(dirname "$OUT_JAR")"
"$JDK_BIN/jar" --create --file "$OUT_JAR" -C "$BUILD" . -C "$RES" .
echo "OK: $OUT_JAR"
