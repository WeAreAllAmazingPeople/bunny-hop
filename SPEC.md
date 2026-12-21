# bunny-hop — SPEC

*A functional heartbeat for RabbitMQ 4 messaging topologies (AMQP 1.0, queues and streams).*

## 1. Problem
Spring Boot checks that it can connect and that its own queues exist. That says nothing
about whether a message published by service A still reaches service C through exchange X,
quorum queue Q, service B and stream S — today, in production, without disturbing the
business messages flowing through the same pipes.

bunny-hop sends **real probe messages along real routes**, collects **hop receipts**,
and turns them into a health verdict that says *whether* a route works and *where* it broke.

## 2. Vocabulary
| Term | Meaning |
|---|---|
| **Service** | A deployable (Spring Boot app) with a unique name, e.g. `orders`. Many instances may run. |
| **Endpoint** | A RabbitMQ destination: a **queue** (classic/quorum) or a **stream**, optionally fed via an exchange + routing key. |
| **Hop** | One leg of a route: an endpoint plus the service that consumes it. |
| **Route** | An ordered list of hops originated by one service: `orders → [orders.q → payments] → [payments.s → shipping]`. |
| **Lane** | How a probe travels a hop. **SHADOW**: through a dedicated probe queue/stream next to the business one. **IN_BAND**: through the business queue/stream itself, filtered out before business code. |
| **Probe** | A signed, small, TTL-bound message that travels a route. |
| **Receipt** | A message each hop's consumer sends back to the probe's origin: "hop *i* of probe *p* reached me". |
| **Verdict** | `UP`, `DEGRADED`, `DOWN`, `UNKNOWN` per route; the worst one wins for the service. |

## 3. Functional requirements

### FR-1 Topology as code
* FR-1.1 Topology is declared once (YAML/properties) and shared by all services; each service
  knows its own name (`pulse.service`) and derives its role: **origin** of some routes,
  **relay** of some hops.
* FR-1.2 A topology is validated on construction: non-empty, unique route ids, every hop
  names a consumer, timeouts > 0, in-band preconditions (FR-4.4). Invalid topologies cannot exist.

### FR-2 Startup check (depth = LOCAL)
* FR-2.1 At startup each service probes every endpoint it touches (publishes to or consumes
  from) with a **self-loop probe** on its own `pulse.local.*` lane: connect → declare/verify → publish
  (confirmed) → consume → verify signature.
* FR-2.2 Each in-band endpoint this service consumes must have a registered **probe guard**
  on its business consumer, or the check fails with `IN_BAND_UNGUARDED`.
* FR-2.4 A queue this service consumes must have a business consumer attached, or its LOCAL check
  fails with "has no consumer" (F-41).
* FR-2.3 Outcome is configurable: `fail-fast` (application refuses to start) or
  `readiness` (starts, readiness = `REFUSING_TRAFFIC` until the check passes).
  Downstream services being absent never fails the startup check.

### FR-3 Periodic check (depth = ROUTE)
* FR-3.1 Every `interval` (default 30 s, ± jitter 20 %) each origin sends one probe per route.
* FR-3.2 At most one probe per route per instance in flight.
* FR-3.3 Results are cached; health endpoints read the cache and never block on the broker.

### FR-4 Multi-hop relay
* FR-4.1 A service consuming hop *i* verifies the probe, sends a receipt *(probe, i)* to the
  origin's reply address and forwards the probe to hop *i+1* (if any).
* FR-4.2 The route succeeds when the receipt of the **last** hop arrives before the timeout.
* FR-4.3 On timeout the verdict names the furthest hop that sent a receipt ("broken after
  hop 1 `payments`, before hop 2 `shipping.stream`").
* FR-4.4 IN_BAND rules:
  * queue hop: the probe enters the business queue; the business consumer **must** be wrapped
    with the probe guard (the library never adds a competing consumer to a business queue).
  * stream hop: the probe is appended to the business stream with a filter value; the
    library reads it with its **own** consumer using a server-side filter (streams are
    non-destructive, so no business message is taken). Business consumers exclude probes
    with the provided server-side filter and/or the guard.
* FR-4.5 SHADOW rules: probe endpoint `pulse.shadow.<endpoint>` (queue or stream of the same
  kind). Only a **direct** exchange carries shadow and local probes, with the reserved routing key
  `pulse.shadow.<endpoint>`. On a topic exchange a `#` binding would copy them into business queues,
  so there they go straight to the probe queue (F-42). Shadow is refused on fanout/headers.
* FR-4.6 A shadow hop sends its receipt only if the business queue exists and has a consumer. An UP
  verdict lists what it did not prove: the routing of exchange-fed shadow hops, and the business
  readers of streams (F-41, ADR-0016).
* FR-4.7 Relaying never runs on the thread that delivered the probe, which may belong to a business
  consumer (F-45).

### FR-5 On-demand check
* FR-5.1 `Pulse#check(depth)` / `Pulse#checkRoute(id)` Java API.
* FR-5.2 Actuator endpoint `GET /actuator/pulse` (cached report) and
  `POST /actuator/pulse` / `POST /actuator/pulse/{routeId}` (run now, blocking ≤ timeout).

### FR-6 Verdict policy
* FR-6.1 Success within `latency-slo` → `UP`; success slower than SLO → `DEGRADED`.
* FR-6.2 Failure → `DEGRADED` (suspect) until `failure-threshold` (default 2) consecutive
  failures, then `DOWN`. One success resets the counter.
* FR-6.3 `UNKNOWN` until the first result. Aggregate = worst of (DOWN > DEGRADED > UNKNOWN > UP).

### FR-7 Probe integrity
* FR-7.1 Probes and receipts are HMAC-SHA256 signed with a shared key; invalid signature →
  dropped and counted (`pulse.probes.rejected{reason=signature}`).
* FR-7.2 Receipts are accepted only for probes that are pending at this instance; late,
  duplicate and foreign receipts are ignored (and counted).

### FR-8 Observability
* Micrometer: `pulse.route.latency` (timer), `pulse.route.status` (gauge), counters for sent,
  receipts, rejected. Structured logs on every verdict transition.

## 4. Non-functional requirements
| Id | Requirement |
|---|---|
| NFR-1 | Probe traffic ≤ 1 msg/hop/interval/instance; probe size < 1 KiB. |
| NFR-2 | Zero business messages consumed, requeued or delayed by the library itself (I-SAFE-1). |
| NFR-3 | Health endpoint answers in < 10 ms (cache). |
| NFR-4 | Survives broker restarts and connection loss; recovers to UP without restart. |
| NFR-5 | Java 21, Spring Boot 4.2, RabbitMQ 4.x, AMQP 1.0 Java client 1.7. |

## 5. Wire format (AMQP 1.0)
| Field | Location | Value |
|---|---|---|
| `x-pulse-probe` | application property | `"true"` — **the marker**; used by guards and filters |
| `x-pulse-kind` | application property | `PROBE` or `RECEIPT` |
| `x-pulse-route`, `x-pulse-id`, `x-pulse-origin`, `x-pulse-hop`, `x-pulse-sent-at`, `x-pulse-reply-to` | application properties | strings |
| `x-pulse-sig` | application property | Base64 HMAC over the canonical form |
| subject | properties | `pulse` |
| ttl | header | route timeout (queues) |
| `x-stream-filter-value` | message annotation | `pulse` (streams, Bloom pre-filter) |

## 6. Safety invariants (shared by TLA+, property tests and broker tests)
* **I-SAFE-1 NoBusinessContamination** — no probe is ever handed to a business handler.
* **I-SAFE-2 NoFalseUp** — verdict UP ⇒ a probe of the current round completed all hops.
* **I-SAFE-3 OnlyPendingCount** — a receipt changes state only if its probe is pending.
* **I-LIVE-1 EventuallyUp** — if channels are eventually reliable, the verdict becomes UP.
* **I-LIVE-2 EventuallyDown** — if a hop is permanently broken, the verdict becomes DOWN.

## 7. Acceptance scenarios (excerpt; all are executable)
1. *Given* a 3-service route with healthy broker *when* the scheduler fires *then* the route is
   UP with per-hop latencies, and no business handler saw a probe.
2. *Given* the hop-2 queue is deleted *when* a check runs *then* the route is DOWN after the
   threshold with "broken after hop 1".
3. *Given* the broker restarts *when* it comes back *then* the route returns to UP without
   restarting any service.
4. *Given* an in-band queue hop whose consumer has no guard *then* the startup check fails with
   `IN_BAND_UNGUARDED`.
5. *Given* a business stream with probes *then* a consumer using `ProbeFilters.excludeProbes`
   receives every business message and zero probes.
6. *Given* Chaos Monkey latency on the business service *then* in-band probes report DEGRADED
   while shadow probes stay UP — the lanes tell different, true stories.
7. *Given* a forged receipt (wrong key) *then* the verdict does not change.

## 8. Out of scope
AMQP 0-9-1 transport (the SPI allows it), cross-vhost federation/shovel routes, UI.
