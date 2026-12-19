# ADR-0012: CI matrix — JDK × Spring Boot × RabbitMQ
* Status: accepted · Date: 2026-12-19

## Decision
* `build`: JDK {21, 25, 27} × Spring Boot {4.1.4, 4.2.1} run unit/property tests and every guardrail.
  The code is compiled with `--release 21` on every JDK: the matrix tests the *runtime* and the
  *toolchain* (Error Prone, NullAway, JaCoCo, SpotBugs) on newer JDKs, while the artifact stays
  usable on 21.
* `integration`: the same × RabbitMQ {4.3, 4.4} as a service container (12 jobs) run broker ITs,
  broker chaos (`rabbitmqctl` forwarded into the container) and Chaos Monkey.
* `quality` (once): PIT on core and visualizer, TLA+ model check (tools jar pinned by SHA-256).
* `sbom` (once): aggregate CycloneDX SBOM as an artifact.
* Boot is switched with `-Dspring-boot.version` (BOM import), verified to resolve 4.1.4 / Spring 7.0.12.
* `fail-fast: false`: one red cell must not hide the others.

## Consequences
+ Every axis was run locally before CI existed (F-26).
− Boot patch versions are pinned in the workflow; Dependabot cannot bump matrix values (F-28).
− 12 integration jobs × ~3 min: acceptable for PRs to `main`.
