# bunny-hop — Tasks

Each task is done test-first. "Done" = tests written first and seen failing, then green,
guardrails green (`mvn verify`), TDD log entry, findings recorded.

| # | Task | Module | Proves |
|---|---|---|---|
| T0 | Build skeleton: multi-module Maven, JSpecify/NullAway/Error Prone, SpotBugs, JaCoCo gates, PIT, ArchUnit smoke | all | guardrails fail the build |
| T1 | TLA+ model of probe/receipt protocol; TLC runs; demonstrate counterexample when guard removed | specs | I-SAFE-1..3, I-LIVE-1..2 |
| T2 | Topology model + validation (routes, hops, lanes, endpoints) | core/api | FR-1 |
| T3 | Probe codec + HMAC signing, tamper detection | core/internal | FR-7.1, wire format |
| T4 | Verdict policy (UP/DEGRADED/DOWN/UNKNOWN, thresholds, aggregation) | core/internal | FR-6 |
| T5 | Probe tracker (pending, receipts, dedupe, stale, furthest hop) | core/internal | FR-7.2, I-SAFE-3 |
| T6 | Relay (verify → receipt → forward) and probe guard | core | FR-4.1, I-SAFE-1 |
| T7 | Engine facade `Pulse` (LOCAL / ROUTE / single route), in-flight limit | core/api | FR-2, FR-3.2, FR-5.1 |
| T8 | Testkit: in-memory broker + chaos transport (drop/dup/delay/corrupt) | testkit | — |
| T9 | Property-based tests (jqwik) of invariants under chaos | core tests | I-SAFE-*, I-LIVE-* |
| T10 | RabbitMQ AMQP 1.0 transport: queues, shadow lane, receipts | rabbitmq | FR-4.5 |
| T11 | Streams: in-band with server-side filters; `ProbeFilters` for business consumers | rabbitmq | FR-4.4, scenario 5 |
| T12 | In-band queue guard (`ProbeGuard`) for business consumers | rabbitmq | FR-4.4, scenario 4 |
| T13 | Spring Boot starter: properties, auto-config, startup check, scheduler, health group, actuator endpoint, metrics | starter | FR-2/3/5/8 |
| T14 | Demo: orders → payments → shipping (queue + stream), 3 Spring contexts on a real broker | demo | scenario 1 |
| T15 | Broker chaos: delete queue, close connections, restart node, memory alarm | demo ITs | scenarios 2, 3, NFR-4 |
| T16 | Chaos Monkey for Spring Boot experiment: latency assault on business service | demo ITs | scenario 6 |
| T17 | ArchUnit rules for module/package boundaries | architecture | Article V |
| T18 | Docs: ADRs, findings, architecture + diagrams, summary, presentation | docs | Article VII |
| T19 | Topology visualizer: Mermaid, PlantUML, Lottie; per-hop live colouring | visualizer | ADR-0011 |
| T20 | `/actuator/pulsetopology/{format}` + golden diagrams from `application.yml` | starter, demo | docs never drift |
| T21 | CycloneDX SBOM per module, aggregate, `/actuator/sbom` | all | ADR-0013 |
| T22 | CI matrix JDK × Boot × RabbitMQ, mutation, TLA+, SBOM; Scorecard, CodeQL, Dependabot | .github | ADR-0012, ADR-0013 |
| T23 | Truthful heartbeat: consumer check, admitted gaps, no topic leaks, self-healing lanes, no hangs | core, testkit, rabbitmq, demo | ADR-0016, FR-4.5 to FR-4.7 |

## Ideas for later (not planned)
| Idea | Why | Priority |
|---|---|---|
| **Prebuilt CI image** with the Maven dependencies already inside, pulled from GitHub's container registry | CI would not depend on Maven Central or on the Actions cache at all; the image becomes a pinned, reviewable set of dependencies. Costs: building and maintaining the image. | low |
| **ClusterFuzzLite** fuzzing of `ProbeCodec.decode` (Jazzer), a few minutes on each PR | Real fuzzing of the code that parses untrusted probe messages; Scorecard Fuzzing 0 → 10. Costs: a Docker build from `base-builder-jvm` (ships an old JDK, so Java 21 and Maven must be added), a Maven build inside the container that cannot use the warm cache (Maven Central rate limits again), base image pinned by digest. Best done together with the prebuilt CI image, which solves the container-plus-cache problem for both. | low |
| **maven-lockfile** (pinned versions and checksums of every dependency, checked in CI) | Supply chain: the build fails if a dependency or its checksum changes unexpectedly, the way lockfiles work in npm or Cargo. It does not reduce downloads. | — |
