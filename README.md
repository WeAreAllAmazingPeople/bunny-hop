# rabbit-pulse

**A functional heartbeat for RabbitMQ 4 messaging topologies** — queues and streams, AMQP 1.0, Spring Boot 4.

Spring Boot tells you the broker is reachable. rabbit-pulse tells you whether a message published by
`orders` still reaches `shipping` through `orders.x → payments.q → payments → shipping.s` **right now**,
and if not, **which hop broke** — without a single probe reaching business code.

```
GET /actuator/pulse
{ "status": "DOWN", "routes": [ { "route": "order-flow", "status": "DOWN",
  "detail": "no receipt from hop 1 (shipping.s -> shipping) within 3000 ms; last receipt: hop 0 (payments.q -> payments)" } ] }
```

## How it works (30 seconds)
1. Every service loads the same **topology** (`pulse.routes`): routes of hops, each hop = endpoint + consuming service + lane.
2. The origin sends a small **HMAC-signed probe** (TTL = timeout). Each hop's service sends a **receipt** to the origin and forwards the probe.
3. Last receipt in time → **UP**; slow → **DEGRADED**; missing → suspect, then **DOWN** with the furthest hop named.
4. Lanes: **SHADOW** (dedicated `pulse.shadow.*` queue/stream on the same exchange — zero contact with business) or **IN_BAND** (through the business queue with a guard, or the business stream with server-side filters).
5. Runs at **startup** (LOCAL self-loops, fail-fast/readiness), **periodically** (jittered), and **on demand** (`POST /actuator/pulse`).

## Use it
```xml
<dependency><groupId>io.rabbitpulse</groupId><artifactId>pulse-spring-boot-starter</artifactId></dependency>
```
```yaml
pulse:
  signing-key: ${PULSE_SIGNING_KEY}        # >= 32 chars, same on all services
  broker.uri: amqp://user:pass@rabbit:5672/%2f
  routes:
    order-flow:
      origin: orders
      timeout: 3s
      latency-slo: 1s
      hops:
        - { endpoint: payments.q, exchange: orders.x, routing-key: order.created, exchange-type: topic, consumer: payments, lane: shadow }
        - { endpoint: shipping.s, kind: stream, consumer: shipping, lane: in-band }
management.endpoint.health.group.heartbeat.include: pulse   # never in liveness (ADR-0005)
```
In-band business consumers:
```java
// queue: guard first
consumerBuilder.queue("invoices.q").messageHandler(ProbeFilters.guarded(pulse.guard("invoices.q"), businessHandler));
// stream: server-side exclusion ([x-pulse-probe] IS NULL)
ProbeFilters.excludeProbes(consumerBuilder.stream().offset(NEXT)).builder().build();
```

## Build & verify
| Command | What runs |
|---|---|
| `mvn verify` | unit + property tests, NullAway/Error Prone, SpotBugs, JaCoCo gates, ArchUnit |
| `mvn verify -Pit` | + RabbitMQ ITs, broker chaos, Chaos Monkey (needs `PULSE_BROKER_URI`, `rabbitmqctl`) |
| `mvn verify -Pmutation -pl pulse-core` | + PIT (fails below 80 %) |
| `specs/tla/check.sh` | TLC: invariants + liveness, and 3 mutants must be caught |

## Evidence (this build)
| Gate | Result |
|---|---|
| Tests | 310 green (`mvn clean install -Pit`, 3 min 08 s) incl. 160 chaos property runs, 10 broker ITs, 4 cluster ITs, 5 broker chaos experiments, 1 Chaos Monkey experiment |
| TLA+ | 231,307 distinct states; all invariants + liveness hold; 3/3 mutants caught |
| PIT (core) | 98.6 % (289/293; 4 equivalent mutants documented) |
| JaCoCo | core 98.3 % lines / 100 % branches · testkit 97.2/90.4 · rabbitmq 90.5/82.5 · starter 88.2/81.7 |
| SpotBugs | 0 (max effort, low threshold) in every module |
| ArchUnit | 8 rules, incl. a fixture proving the rules bite |

## Read more
[CONSTITUTION](CONSTITUTION.md) · [SPEC](SPEC.md) · [TASKS](TASKS.md) · [Architecture](docs/architecture.md) ·
[ADRs](docs/adr) · [Findings](docs/findings.md) · [TDD log](docs/tdd-log.md) · [TLA+ spec](specs/tla/PulseProtocol.tla)
