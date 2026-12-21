# bunny-hop — Architecture

> A functional heartbeat for RabbitMQ 4 topologies. Real probes travel real routes; every hop sends a
> signed receipt; the origin turns receipts into a verdict that says **whether** and **where** a route broke.

## 1. Modules (deep modules, narrow interfaces)

```mermaid
flowchart LR
  subgraph app["Your Spring Boot service"]
    biz["business code<br/>(+ InBandGuard / ProbeFilters on in-band endpoints)"]
  end
  starter["pulse-spring-boot-starter<br/><i>properties → topology, startup check,<br/>scheduler, health, /actuator/pulse, metrics</i>"]
  rabbit["pulse-rabbitmq<br/><i>AMQP 1.0 transport, lanes,<br/>ProbeFilters</i>"]
  core["pulse-core<br/><b>api</b> · <b>spi</b> · internal<br/><i>topology, codec+HMAC, tracker,<br/>verdicts, relay, engine</i>"]
  testkit["pulse-testkit<br/><i>in-memory chaos broker</i>"]
  arch["pulse-architecture<br/><i>ArchUnit rules</i>"]
  app --> starter --> rabbit --> core
  biz -. "guard / filter" .-> rabbit
  testkit --> core
  arch -. checks .-> core & rabbit & starter & testkit
```

| Module | Hides (the design decision) | Interface (what callers see) |
|---|---|---|
| `pulse-core` | probe protocol, signing, correlation, flap damping, relay rules | `Pulse` (4 methods), `Topology`/`Route` builders, `ProbeTransport` SPI (5 methods) |
| `pulse-rabbitmq` | AMQP 1.0 addressing, lane declarations, stream filters, confirms, recovery | `AmqpProbeTransport`, `ProbeFilters` |
| `pulse-spring-boot-starter` | Spring lifecycle, scheduling with jitter, health mapping, metrics | `pulse.*` properties, `/actuator/pulse`, health contributor `pulse` |
| `pulse-testkit` | RabbitMQ consumption semantics + fault injection + ground truth | `InMemoryBroker`, `Chaos` |
| `pulse-visualizer` | layout, per-hop colouring, three output formats | `Diagrams.render(topology, health?, format)` |

Rules enforced by ArchUnit: core is pure Java; `api` depends on nothing else; `spi` only on `api`;
`internal` invisible outside core; dependencies point inward; no package cycles; every package `@NullMarked`.

## 2. One probe, three hops

```mermaid
sequenceDiagram
  autonumber
  participant O as orders (origin)
  participant PQ as pulse.shadow.payments.q
  participant P as payments (relay)
  participant S as shipping.s (stream, in-band)
  participant SH as shipping (relay)
  participant R as pulse.reply.orders.{id}
  O->>PQ: probe(hop 0), TTL = timeout, HMAC (never through a topic exchange)
  PQ->>P: deliver
  P->>P: business queue exists and has a consumer?
  P->>R: receipt(hop 0)
  P->>S: probe(hop 1) + x-stream-filter-value=pulse
  S->>SH: pulse's own reader (Bloom + property filter)
  SH->>R: receipt(hop 1) = last hop
  R->>O: verdict UP · latencies on origin clock · not proven: routing orders.x → payments.q, reader of shipping.s
  Note over O: no receipt in time → "no receipt from hop 1 (shipping.s → shipping)<br/>last receipt: hop 0 (payments.q → payments)"
```

## 3. Lanes

```mermaid
flowchart TB
  subgraph shadow["SHADOW lane (default)"]
    x1["business exchange"] -- "business key" --> bq1["business queue"] --> bc1["business consumer"]
    x1 -- "direct exchange only: pulse.shadow.&lt;endpoint&gt;" --> sq["pulse.shadow.&lt;endpoint&gt;"] --> pr1["pulse relay"]
  end
  subgraph inband_q["IN_BAND queue"]
    bq2["business queue"] --> g["InBandGuard"]
    g -- "probe" --> pr2["pulse relay"]
    g -- "business" --> bc2["business code"]
  end
  subgraph inband_s["IN_BAND stream"]
    st["business stream"] -- "SQL [x-pulse-probe] IS NULL" --> bc3["business reader"]
    st -- "filter value pulse + property" --> pr3["pulse's own reader"]
  end
```

## 4. Verdict state machine (per route)

```mermaid
stateDiagram-v2
  [*] --> UNKNOWN
  UNKNOWN --> UP: success ≤ SLO
  UNKNOWN --> DEGRADED: success > SLO / 1st failure
  UP --> DEGRADED: success > SLO / failure (suspect n/threshold)
  DEGRADED --> DOWN: failures ≥ threshold
  DEGRADED --> UP: success ≤ SLO
  DOWN --> UP: success ≤ SLO
  UNKNOWN --> DOWN: IN_BAND_UNGUARDED (config error, no damping)
```

## 5. When checks run

| Trigger | Depth | Blocks? | Effect |
|---|---|---|---|
| Startup (`ApplicationRunner` / `ApplicationReadyEvent`) | LOCAL: self-loop on every touched endpoint + endpoint inspection + guard check | ≤ local timeout | fail-fast / readiness REFUSING_TRAFFIC / log-only |
| Scheduler (interval ± 20 % jitter) | LOCAL + ROUTES | background thread | cached verdicts → health, metrics, logs |
| `POST /actuator/pulse[/{route}]`, `Pulse#check` | either | ≤ route timeout | same cache, returned to caller |

## 6. Deployment view

```mermaid
flowchart LR
  subgraph k8s["Kubernetes / VMs"]
    o1["orders ×N"]; p1["payments ×N"]; s1["shipping ×N"]
  end
  subgraph rmq["RabbitMQ 4 cluster"]
    q1[(payments.q quorum)]; s2[(shipping.s stream)]; q3[(invoices.q quorum)]
    sh[(pulse.shadow.*)]; lo[(pulse.local.*)]; re[(pulse.reply.* exclusive)]
  end
  cfg["shared config<br/>pulse.routes"] --> o1 & p1 & s1
  o1 & p1 & s1 <-- "business connection" --> rmq
  o1 & p1 & s1 <-- "pulse-&lt;service&gt; connection" --> rmq
  prom["Prometheus / alerting"] -- "pulse.route.status, latency" --> o1 & p1 & s1
```

## 7. Safety invariants and where they are proven

| Invariant | TLA+ | Property test | Real broker |
|---|---|---|---|
| I-SAFE-1 no business contamination | `NoBusinessContamination` (+ mutant `Unguarded`) | `probesSeenByBusiness == 0` over 40 seeds | `AmqpProbeTransportIT`, `DemoClusterIT` ground truth |
| I-SAFE-2/3 no false UP | `NoFalseUp` (+ mutants `AcceptStale`, `NoSignature`) | UP ⇒ ground-truth last-hop delivery; never UP with a business queue or its consumer gone; wrong-key relays never UP | forged receipts rejected (`Integrity` tests); `TruthfulHeartbeatIT` breaks the business path |
| I-LIVE-1 eventually UP | `EventuallyUp` (per-message fairness, F-03) | duplicates + reordering → UP | recovery after connection drop / node restart |
| I-LIVE-2 eventually DOWN | `EventuallyDown` | broken hop → DOWN and localised | dead service, deleted queue, memory alarm |

## 8. Seeing the topology

`GET /actuator/pulsetopology/{mermaid|plantuml|lottie}` draws the whole topology, coloured by this
service's latest verdicts: hops that worked green, the broken hop amber or red, hops never reached grey.
Generated samples (kept in sync with `application.yml` by a golden test):
[Mermaid](diagrams/topology-live.mmd) · [PlantUML](diagrams/topology-live.puml) ·
[Lottie](diagrams/topology-live.json) (drop it on lottiefiles.com/preview).

![live topology](diagrams/topology-live.mermaid.png)

## 9. Known limits
* Stream hops fan out by instance count (F-12). 
* The shadow lane sees a deleted business queue and a missing consumer, but not a missing *binding*, and
  not whether the consumer makes progress. In-band proves all of it. No lane proves a business
  *stream* reader. UP verdicts list these gaps (ADR-0016).
* Key rotation needs a dual-key verifier (not built). AMQP 0-9-1 transport not built (SPI ready).
