# ADR-0008: In-band streams — library-owned filtered reader, SQL filter for business readers
* Status: accepted · Date: 2026-12-19

## Context
Streams are non-destructive: a second reader takes nothing away from business readers. RabbitMQ 4.2
offers Bloom filters (per chunk, false positives) and SQL filter expressions (per message, exact).

## Decision
* Probes appended to a business stream carry `x-stream-filter-value=pulse` and the marker property.
* The relay reads with its **own** consumer at offset `next` using Bloom + property filter → it sees only probes.
* Business readers add `ProbeFilters.excludeProbes(...)` → SQL `[x-pulse-probe] IS NULL` (verified on 4.2.2, F-09).

## Consequences
+ Business stream readers never see probes, server-side; slow business code never delays stream probes (F-18).
− Probes occupy a little stream retention.
− Fan-out by instance count on consecutive stream hops (F-12).
