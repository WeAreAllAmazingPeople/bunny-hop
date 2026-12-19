# ADR-0009: Verify the protocol three times — model, properties, real broker
* Status: accepted · Date: 2026-12-19

## Decision
| Layer | Tool | Evidence |
|---|---|---|
| Design | TLA+ / TLC | invariants + liveness on 231,307 states; 3 mutants must be caught (`specs/tla/check.sh`) |
| Logic | JUnit + property tests on an in-memory chaos broker | 40 seeds × 4 invariants (drop, duplicate, reorder, forge, blackhole) |
| Reality | RabbitMQ 4.2.2 ITs, broker chaos (`rabbitmqctl`), Chaos Monkey for Spring Boot | 10 adapter ITs, 4 cluster ITs, 5 broker experiments, 1 assault |
| Code quality | NullAway, Error Prone, SpotBugs, JaCoCo, PIT, ArchUnit | all gates fail the build |

## Consequences
+ TLC found the livelock (F-03) before any code existed; engine tests found F-06; Chaos Monkey found F-16.
− Full build ≈ 3 minutes with ITs; PIT adds ≈ 1 minute on core (separate profile).
