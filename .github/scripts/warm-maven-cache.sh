#!/usr/bin/env bash
# Fills ~/.m2 with everything the CI jobs resolve, so they don't each hit Maven Central (F-32).
# Run by ci.yml's warmup job; also usable locally with -Dmaven.repo.local=... in MAVEN_ARGS.
set -euo pipefail

# Compile and package (tests compiled, not run) for each Boot version in the matrix:
# dependencies, annotation processors (Error Prone, NullAway), SpotBugs, JaCoCo, CycloneDX.
for boot in 4.1.4 4.2.1; do
  ./mvnw install -Pit -DskipTests -Dspring-boot.version="$boot"
done

# Plugins and plugin dependencies of the opt-in profiles (PIT and its JUnit 5 plugin).
./mvnw dependency:go-offline -Pit,mutation

# Surefire and Failsafe resolve their JUnit Platform provider only when tests run.
surefire=$(./mvnw -q help:evaluate -Dexpression=surefire.version -DforceStdout)
./mvnw dependency:get -Dartifact="org.apache.maven.surefire:surefire-junit-platform:${surefire}"

# The aggregate SBOM goal the sbom job calls by its full name.
./mvnw org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom

# Don't cache this project's own snapshots.
rm -rf "${HOME}/.m2/repository/io/rabbitpulse"
