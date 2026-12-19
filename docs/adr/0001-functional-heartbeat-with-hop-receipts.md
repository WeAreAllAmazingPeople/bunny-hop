# ADR-0001: A functional heartbeat — real probes with hop receipts
* Status: accepted · Date: 2026-12-19

## Context
Connection checks and "queue exists" checks prove that pieces exist, not that a message can get from
service A through exchange X, queue Q, service B and stream S to service C *now*. Alternatives considered:

| Option | Why not (alone) |
|---|---|
| Broker metrics / management API (consumer counts, queue depth) | Says "a consumer is attached", not "it processes". Needs management plugin access from every app. |
| Distributed tracing of business traffic | Only sees paths that business traffic happens to take; silent at night; no verdict. |
| Synthetic *business* messages | Pollute business data, side effects, audits. |
| End-to-end echo only (one message, back at the end) | Says *that* it broke, not *where*. |

## Decision
Send small **signed probe messages along declared routes**. The consumer of every hop sends a
**receipt** to the origin and forwards the probe. The route is UP when the last hop's receipt arrives
in time; otherwise the furthest receipt localises the break. One mechanism serves startup (LOCAL
self-loops), periodic and on-demand checks (Ousterhout: one general mechanism, not three).

## Consequences
+ Proves the real path, localises failures, works for queues and streams.
+ Protocol is small enough to model-check (specs/tla) and property-test.
− Every service on a route must embed the library (it must relay). Non-pulse consumers can only be covered by shadow lanes or LOCAL checks.
− Probe traffic: one tiny message per hop per interval per origin instance (NFR-1).
