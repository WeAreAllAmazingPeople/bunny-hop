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
* **Pull requests run the outer versions only** (2 build + 2 integration jobs): JDK 21 and 27,
  Boot 4.2, RabbitMQ 4.4. **Pushes to `main`, a nightly run and manual runs** run the full matrix
  (6 + 12). Revised 2026-12-20: on PRs the full matrix cost more waiting, and more exposure to Maven
  Central rate limits, than it found; a break in a middle version shows up on `main` within a day.
* Every job except the cache warm-up uses exactly the warm-up's cache and cannot download: a blocked
  mirror for every repository (`.github/maven-no-downloads.xml`) fails the build on any download (F-38).
* Branch protection requires only the `ci-ok` gate, never matrix check names (F-34).

## Consequences
+ Every axis was run locally before CI existed (F-26).
− Boot patch versions are pinned in the workflow; Dependabot cannot bump matrix values (F-28).
− A PR can merge with a break that only JDK 25, Boot 4.1 or RabbitMQ 4.3 would have shown; the
  push to `main` and the nightly run catch it after the merge, not before.
