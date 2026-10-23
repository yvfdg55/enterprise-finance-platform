#!/bin/sh
set -eu

MAVEN_VERSION="3.9.11"
MAVEN_HOME="${MAVEN_USER_HOME:-${HOME}/.m2}/wrapper/dists/apache-maven-${MAVEN_VERSION}"
MAVEN_BIN="${MAVEN_HOME}/apache-maven-${MAVEN_VERSION}/bin/mvn"

if [ ! -x "${MAVEN_BIN}" ]; then
  mkdir -p "${MAVEN_HOME}"
  ARCHIVE="${MAVEN_HOME}/apache-maven-${MAVEN_VERSION}-bin.tar.gz"
  curl --fail --location --silent --show-error \
    "https://archive.apache.org/dist/maven/maven-3/${MAVEN_VERSION}/binaries/apache-maven-${MAVEN_VERSION}-bin.tar.gz" \
    --output "${ARCHIVE}"
  tar -xzf "${ARCHIVE}" -C "${MAVEN_HOME}"
  rm -f "${ARCHIVE}"
fi

exec "${MAVEN_BIN}" "$@"
