#!/usr/bin/env bash
# Fills ~/.m2 with everything the CI jobs resolve, so they don't each hit Maven Central (F-32).
# Run by ci.yml's warmup job; also usable locally with -Dmaven.repo.local=... in MAVEN_ARGS.
set -euo pipefail

# Compile and package (tests compiled, not run) for each Boot version in the matrix:
# dependencies, annotation processors (Error Prone, NullAway), SpotBugs, JaCoCo, CycloneDX.
# Not with -Pit: that profile sets skipITs=false, which runs the broker ITs even under
# -DskipTests, and the warmup runner has no broker (F-32).
for boot in 4.1.4 4.2.1; do
  ./mvnw install -DskipTests -Dspring-boot.version="$boot"
done

# Plugins and plugin dependencies of the opt-in profiles (PIT and its JUnit 5 plugin).
./mvnw dependency:go-offline -Pit,mutation

# Surefire and Failsafe resolve their JUnit Platform provider and its classpath only when tests
# actually run; fetching the provider by name missed some of them (e.g. jspecify). So run
# pulse-core's unit tests (no broker needed) once per Boot version.
for boot in 4.1.4 4.2.1; do
  ./mvnw test -pl pulse-core -Djacoco.skip=true -Dspring-boot.version="$boot"
done

# The aggregate SBOM goal the sbom job calls by its full name.
./mvnw org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom

# Don't cache this project's own snapshots.
rm -rf "${HOME}/.m2/repository/be/amazingpeople"
