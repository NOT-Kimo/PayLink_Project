#!/bin/sh
# Maven Wrapper script for Unix/macOS
# Downloads Maven if not cached, then runs it.

set -e

MAVEN_PROJECTBASEDIR="${MAVEN_BASEDIR:-$(cd "$(dirname "$0")" && pwd)}"
MAVEN_WRAPPER_PROPERTIES="$MAVEN_PROJECTBASEDIR/.mvn/wrapper/maven-wrapper.properties"

if [ -f "$MAVEN_WRAPPER_PROPERTIES" ]; then
  MAVEN_DIST_URL=$(grep "distributionUrl" "$MAVEN_WRAPPER_PROPERTIES" | cut -d'=' -f2-)
fi

MAVEN_DIST_URL="${MAVEN_DIST_URL:-https://repo.maven.apache.org/maven2/org/apache/maven/apache-maven/3.9.9/apache-maven-3.9.9-bin.zip}"
MAVEN_HOME="$HOME/.m2/wrapper/dists/apache-maven-3.9.9"

if [ ! -d "$MAVEN_HOME" ]; then
  echo "Downloading Maven..."
  mkdir -p "$MAVEN_HOME"
  TMPFILE=$(mktemp)
  if command -v curl > /dev/null 2>&1; then
    curl -fsSL "$MAVEN_DIST_URL" -o "$TMPFILE"
  elif command -v wget > /dev/null 2>&1; then
    wget -q "$MAVEN_DIST_URL" -O "$TMPFILE"
  else
    echo "Error: curl or wget required" >&2
    exit 1
  fi
  unzip -qo "$TMPFILE" -d "$HOME/.m2/wrapper/dists"
  rm -f "$TMPFILE"
fi

exec "$MAVEN_HOME/bin/mvn" "$@"
