# rabbit-pulse — Constitution

These are the non-negotiable rules for this codebase. The SPEC says *what* we build;
this document says *how we are allowed to build it*. A change that breaks an
article is a defect, even if every test is green.

## Article I — Do no harm to production traffic
1. A probe must never be processed by business logic. Every place a probe can
   reach a business consumer has a guard, and the guard is verified at startup.
2. A probe must never steal, reorder, requeue or delay a business message that
   it did not already share a consumer with.
3. A probe must not outlive its usefulness: queue probes carry a TTL equal to the
   route timeout, so a dead consumer never piles up probes.
4. When in doubt, the safe lane wins: **shadow** is the default; **in-band** is opt-in
   per route and refused when its preconditions cannot be proven.

## Article II — Tell the truth about health
1. **No false UP.** A route is UP only if a probe of *this* check traversed every hop
   and came back within the timeout, with a valid signature.
2. Stale, duplicate, foreign or forged receipts never change a verdict.
3. Health of *downstream* systems never kills *this* process: heartbeat results feed a
   dedicated health group and readiness (opt-in), **never liveness**.
4. Every non-UP verdict names *where* it broke (the furthest hop that answered).

## Article III — Test first. No excuses.
1. No production line without a failing test that demanded it (red → green → refactor).
   The TDD log (`docs/tdd-log.md`) records the red and green evidence per task.
2. Safety properties exist three times: as a TLA+ invariant, as a property-based
   test, and as an executable test against a real RabbitMQ 4 broker.
3. Mutation testing (PIT) guards test strength; surviving mutants are killed or
   explained in the findings log.

## Article IV — Guardrails are part of the build, not a suggestion
| Tool | Gate |
|---|---|
| JSpecify + NullAway | `@NullMarked` everywhere; NullAway errors fail the compile |
| Error Prone | default checks, warnings reviewed |
| SpotBugs | max effort, low threshold; any bug fails `verify` |
| JaCoCo | line ≥ 90 %, branch ≥ 85 % on core; ≥ 80/70 % on adapters |
| PIT | mutation score ≥ 80 % on core |
| ArchUnit | module and layer rules (Article V) fail the build |
| TLA+ / TLC | model checked; counterexamples documented |
| Chaos | broker chaos + Chaos Monkey for Spring Boot experiments |

## Article V — Deep modules, narrow interfaces (Ousterhout)
1. Each module hides a real design decision behind a small interface.
   *Callers should know less after we ship, not more.*
2. `pulse-core` is pure Java. No Spring, no RabbitMQ, no logging framework.
3. Dependencies point inward: `starter → rabbitmq → core`, `testkit → core`.
   Nothing depends on the starter. Nothing in core depends on an adapter.
4. Packages are `api` (stable, public), `spi` (for adapters), `internal` (anything
   else). Outside a module, only `api`/`spi` may be referenced.
5. Define errors out of existence where we can: invalid topologies are rejected at
   construction; there is no half-valid `Route`.
6. Prefer one general mechanism (a probe with hop receipts) to several special ones.

## Article VI — Small steps, always green
1. Integrate continuously: the main branch builds with `mvn verify` at every commit.
2. Simple design: pass the tests, reveal intention, no duplication, fewest elements.
3. Refactor mercilessly — but only on green.

## Article VII — Write it down
1. Every significant decision gets an ADR (context, decision, consequences).
2. Surprises go into `docs/findings.md` the moment they happen.
3. Diagrams live next to the code as text (Mermaid) so they are reviewed like code.
