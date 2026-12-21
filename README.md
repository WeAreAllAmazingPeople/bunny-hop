# ⚠️ EXPERIMENTAL IMPLEMENTATION — NOT FOR PRODUCTION USE ⚠️

> [!CAUTION]
> **bunny-hop is an experimental implementation of an architectural idea:** a functional heartbeat
> that proves messages still get through a RabbitMQ topology. The idea is the point; this code is one
> attempt at it. It was designed and built by an AI assistant (Claude) in a single working session,
> as an exploration of XP, TDD and formal methods applied to messaging health.
>
> * **Not production-ready.** No human code review, no security review, no load testing, no
>   production use. APIs, configuration and wire format may change without notice.
> * **Not maintained.** Security problems will not be fixed; see [SECURITY.md](SECURITY.md).
> * **Not released.** No artifacts are published to Maven Central or anywhere else.
> * **Verified only by the machine that built it.** Integration and chaos tests ran against local
>   RabbitMQ 4.2–4.4 brokers in a sandbox.
> * **Disposable.** The code can be regenerated at any time from the [SPEC](SPEC.md); read the
>   [findings](docs/findings.md) before relying on anything in it.
>
> Use it to learn from, to argue with, or as a starting point — at your own risk.
> **Noncommercial use only** for the code (see [License](#license)).
> Not affiliated with or endorsed by Broadcom or the RabbitMQ or Spring projects; see [TRADEMARKS.md](TRADEMARKS.md).

---

# bunny-hop

*Formerly rabbit-pulse.*

[![ci](https://github.com/weareallamazingpeople/bunny-hop/actions/workflows/ci.yml/badge.svg)](https://github.com/weareallamazingpeople/bunny-hop/actions/workflows/ci.yml)
[![OpenSSF Scorecard](https://api.scorecard.dev/projects/github.com/WeAreAllAmazingPeople/bunny-hop/badge)](https://scorecard.dev/viewer/?uri=github.com/WeAreAllAmazingPeople/bunny-hop)
[![OpenSSF Baseline](https://www.bestpractices.dev/projects/18424/baseline)](https://www.bestpractices.dev/projects/18424)
![status: experimental](https://img.shields.io/badge/status-experimental-red)
![code: PolyForm Noncommercial](https://img.shields.io/badge/code-PolyForm%20Noncommercial%201.0.0-blue)
![docs: CC BY 4.0](https://img.shields.io/badge/docs-CC%20BY%204.0-lightgrey)

**A functional heartbeat for RabbitMQ 4 messaging topologies** — queues and streams, AMQP 1.0, Spring Boot 4.

Spring Boot tells you the broker is reachable. bunny-hop sends probes along
`orders → payments.q → payments → shipping.s → shipping` **right now** and tells you **which hop broke**,
without a single probe reaching business code. How much an UP proves depends on the lane, and the verdict
says what it did not prove:

| | SHADOW (default) | IN_BAND |
|---|---|---|
| services alive, broker accepts and delivers | yes | yes |
| business queue exists and has a consumer | yes | yes |
| exchange routes to the business queue | **no** | yes |
| the business consumer is making progress | **no** | yes (queues) |
| the business *stream* reader is alive | **no** | **no** |

```
GET /actuator/pulse
{ "status": "DOWN", "routes": [ { "route": "order-flow", "status": "DOWN",
  "detail": "no receipt from hop 1 (shipping.s -> shipping) within 3000 ms; last receipt: hop 0 (payments.q -> payments)" } ] }
```

## How it works (30 seconds)
1. Every service loads the same **topology** (`pulse.routes`): routes of hops, each hop = endpoint + consuming service + lane.
2. The origin sends a small **HMAC-signed probe** (TTL = timeout). Each hop's service sends a **receipt** to the origin and forwards the probe.
3. Last receipt in time → **UP**; slow → **DEGRADED**; missing → suspect, then **DOWN** with the furthest hop named.
4. Lanes: **SHADOW** (dedicated `pulse.shadow.*` queue/stream next to the business one, which is only inspected) or **IN_BAND** (through the business queue with a guard, or the business stream with server-side filters).
5. Runs at **startup** (LOCAL self-loops, fail-fast/readiness), **periodically** (jittered), and **on demand** (`POST /actuator/pulse`).

## Use it
```xml
<dependency><groupId>be.amazingpeople</groupId><artifactId>pulse-spring-boot-starter</artifactId></dependency>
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

## See it
`GET /actuator/pulsetopology/mermaid` (or `plantuml`, `lottie`) draws the topology coloured by live
verdicts: green hops worked, red/amber is where it broke, grey was never reached.
The Lottie map animates a probe along every route and stops it at the break.

![live topology](docs/diagrams/topology-live.mermaid.png)

## Build & verify
| Command | What runs |
|---|---|
| `./mvnw verify` | unit + property tests, NullAway/Error Prone, SpotBugs, JaCoCo gates, ArchUnit, golden diagrams, SBOM |
| `mvn verify -Pit` | + RabbitMQ ITs, broker chaos, Chaos Monkey (needs `PULSE_BROKER_URI`, `rabbitmqctl`) |
| `mvn verify -Pmutation -pl pulse-core` | + PIT (fails below 80 %) |
| `specs/tla/check.sh` | TLC: invariants + liveness, and 3 mutants must be caught |

## CI
GitHub Actions runs JDK 21/25/27 × Spring Boot 4.1/4.2 for the build, × RabbitMQ 4.3/4.4 for the
broker and chaos tests (18 jobs) on every push to `main` and nightly; pull requests run the outer
versions only (4 jobs). Plus mutation testing, TLA+, SBOM, CodeQL and OpenSSF Scorecard. Only the
cache warm-up job downloads from Maven Central; every other job is blocked from downloading.
See [ADR-0012](docs/adr/0012-ci-matrix.md) and [supply chain](docs/supply-chain.md).

## Evidence (this build)
| Gate | Result |
|---|---|
| Tests | 432 green (`mvn clean install -Pit`, 4 min 21 s) incl. 200 chaos property runs, 11 broker ITs, 4 cluster ITs, 4 business-path experiments, 5 broker chaos experiments, 1 Chaos Monkey experiment |
| TLA+ | 231,307 distinct states; all invariants + liveness hold; 3/3 mutants caught |
| PIT (core) | 98.5 % (319/324) |
| JaCoCo | core 98.6 % lines / 100 % branches · testkit 98.0/91.7 · rabbitmq 88.9/81.0 · starter 89.0/83.3 |
| SpotBugs | 0 (max effort, low threshold) in every module |
| ArchUnit | 8 rules, incl. a fixture proving the rules bite |

## Read more
[CONSTITUTION](CONSTITUTION.md) · [SPEC](SPEC.md) · [TASKS](TASKS.md) · [Architecture](docs/architecture.md) ·
[ADRs](docs/adr) · [Supply chain](docs/supply-chain.md) · [Security](SECURITY.md) · [Findings](docs/findings.md) · [TDD log](docs/tdd-log.md) · [TLA+ spec](specs/tla/PulseProtocol.tla)

## License
Copyright 2026 Amazing People. Dual-licensed by path, see [NOTICE](NOTICE):

* **The ideas and the way of working** (this README, `CONSTITUTION.md`, `SPEC.md`, `TASKS.md`,
  `docs/`, `specs/`): [CC BY 4.0](LICENSE-DOCS). Share and adapt them, also commercially, with credit:
  *"bunny-hop by Amazing People, CC BY 4.0"*.
* **The code** (everything else): [PolyForm Noncommercial 1.0.0](LICENSE). Use, change and share it
  for noncommercial purposes; ask for anything commercial.

The code is a disposable by-product, regenerable from the SPEC; the SPEC and the way of working are
the point. See [ADR-0014](docs/adr/0014-licensing.md).

## Trademarks
RabbitMQ is a trademark of Broadcom, Inc. in the U.S. and other countries. Spring and Spring Boot are
trademarks of Broadcom Inc. and/or its subsidiaries. Java is a trademark of Oracle and/or its
affiliates. All other names are the property of their respective owners. This project is independent
and claims no rights in, nor approval for, any of them. See [TRADEMARKS.md](TRADEMARKS.md).
