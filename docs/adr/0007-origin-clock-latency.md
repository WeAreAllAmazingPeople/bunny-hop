# ADR-0007: All latencies on the origin's clock
* Status: accepted · Date: 2026-12-19

## Decision
Per-hop latency = arrival of hop *i*'s receipt at the origin − send time, both read from the origin's
clock. Relays add no timestamps. Wire precision is milliseconds; probes truncate on creation (F-06).

## Consequences
+ Immune to clock skew between hosts (F-05).
− Hop latency includes the receipt's return trip; fine for SLOs, not for micro-profiling.
