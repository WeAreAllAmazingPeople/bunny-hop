# ADR-0003: Two lanes per hop — SHADOW (default) and IN_BAND (opt-in)
* Status: accepted · Date: 2026-12-19 · Decided with the product owner (question 2)

> Amended by [ADR-0016](0016-what-up-proves.md) (2026-12-21): what SHADOW proves, and topic exchanges.

## Context
"Probes must never interfere with business messages" competes with "prove the business path".

## Decision
Every hop picks a lane:

| | SHADOW | IN_BAND |
|---|---|---|
| Where the probe travels | `pulse.shadow.<endpoint>` (same kind; bound to the same exchange with reserved key `pulse.shadow.<endpoint>`) | the business queue/stream itself |
| Who consumes it | pulse's own consumer in the hop's service | queue: the **business consumer**, through `InBandGuard` · stream: pulse's own **filtered** consumer |
| Proves | broker, vhost, exchange routing, permissions, the service is alive | all of that **plus** the business queue and its consumer are moving *now* |
| Risk to business | none | queue: needs the guard (verified at startup) · stream: business readers should filter |

Naming lives in one place (`ProbeLane`); `pulse.` is a reserved prefix that business endpoints may not use.
Shadow is **refused** on fanout/headers exchanges (keys are ignored there; probes would leak).
LOCAL self-loops use `pulse.local.<service>.<endpoint>` so services never steal each other's probes.

## Consequences
+ Teams start safe (shadow) and opt into in-band where consumer liveness matters (F-17, F-18).
+ The library never adds a competing consumer to a business queue (Constitution I.2).
− Topic exchanges with a `#` binding would also match shadow keys; documented, and in-band is the honest choice there.
