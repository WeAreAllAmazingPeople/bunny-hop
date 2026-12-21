# TDD log

Red → green evidence per task. "Red" is the first failing run of the new tests (usually a
compile failure because the production type does not exist yet, then an assertion failure).

| Task | Red | Green | Refactor |
|---|---|---|---|
| T0 guardrails | Canary class `return null;` in a `@NullMarked` package → `[NullAway] returning @Nullable expression` build failure | Canary removed, compile clean | — |
| T1 TLA+ | `EventuallyUp` violated (livelock, F-03); 3 mutant configs violate their invariant | 231,307 distinct states, all invariants + liveness hold; mutants caught | Fairness rewritten per message |
| T2 topology | 196 compile errors (types absent) | 27 tests | builder added after first green |
| T3 codec + HMAC | 68 compile errors | 13 tests (tamper, foreign props, ordering, wrong key, malformed) | — |
| T4/T5 verdicts + tracker | 172 compile errors | 62 tests total | — |
| T6/T7 engine, relay, guard | 118 compile errors; then **7 assertion failures**: every success timed out → F-06 (precision bug) | 89 tests | dead code removed after PIT (F-07) |
| Mutation round | PIT 84 % (49 survivors) | 102 tests, PIT 98.6 % | `record()` simplified, redundant init removed |
| T8/T9 testkit + properties | 10 compile errors; then 1 error (null guard in `ConcurrentHashMap`) | 46 tests, 160 property runs (40 seeds × 4 invariants) | transport `close()` really detaches |
| T10–T12 RabbitMQ adapter | 10 compile errors; 1 API mismatch (`stream().maxLengthBytes`) | 10 ITs on RabbitMQ 4.2.2 first run | control reader added to prove the filter works (F-09) |
| T13 starter | 22 compile errors; bean-name clash; runner not invoked by context runner; 3 SpotBugs (1 real race) | 14 tests, SpotBugs 0 | `PulseAmqpConnection` hides env + connection |
| T14 demo | 4 compile errors; NullAway on Spring 7 `getWebServer()`; F-13; F-14 | 4 ITs (3 real Spring Boot apps) | — |
| T15 broker chaos | — (experiments; hypotheses written first) | 5/5 experiments | — |
| T16 Chaos Monkey | F-15 (startup), F-16 (NPE through proxy) | 1 experiment | state via methods |
| T17 ArchUnit | fixture `ForbiddenFrameworkUse` → rule reports a violation | 8 rules green on production code | — |
| T19 visualizer | 60 compile errors; `failedAtHop` 16 compile errors first; PIT 67 % (F-24); frames showed 2 visual defects (F-25) | 32 tests, PIT 95 %, lottie-web plays 130 frames without errors, Mermaid CLI renders | dead branches removed |
| T20 actuator + golden | 6 compile errors; golden test red until files generated | 16 starter tests; golden diagrams in sync | — |
| T21 SBOM | `DemoClusterIT` expected 200 from `/actuator/sbom/application`, got 404 | CycloneDX 1.6, 83 components served; aggregate 86 | — |
| T22 CI | actionlint: `job` context in job-level env (F-23) | actionlint clean; every axis run locally (F-26) | — |
| T23 truthful heartbeat (F-41..F-45) | 9 failing tests in core; the broker experiments of the review reproduced F-41, F-42 and F-43 on the old code | see README, Evidence | a test asserting the false UP replaced |
