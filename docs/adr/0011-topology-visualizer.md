# ADR-0011: One graph model, three renderers, live colouring
* Status: accepted · Date: 2026-12-19

## Context
The shared topology is the system's architecture in code. People need to *see* it in docs (Mermaid,
PlantUML) and see *health* in motion (LottieFiles), without a second source of truth.

## Decision
* New pure-Java module `pulse-visualizer`: `Diagrams.render(topology, health?, format)`.
  Internally one format-neutral `Graph` (nodes, edges, route lanes) feeds three renderers.
* Colour per **hop**, from what the latest probe proved: hops before the break worked (green), the
  broken hop takes the verdict (amber/red), later hops were never reached (grey). This needed the
  failing hop in the verdict: `RouteHealth.failedAtHop` (F-20).
* Shadow lanes are dashed, in-band solid. Queues are cylinders/`queue`, streams hexagons/`collections`.
* Lottie: one lane per route; a probe dot travels it and stops at the failed endpoint, where a ring
  pulses. System font (`fOrigin: n`), no embedded glyphs (F-21).
* Served live by `GET /actuator/pulsetopology/{mermaid|plantuml|lottie}[?live=false]`; golden files
  in `docs/diagrams/` are generated from the demo's `application.yml` and checked by a test.
* ArchUnit: the visualizer may only see `core.api`.

## Consequences
+ Diagrams can't drift from configuration (golden test); one picture model, three outputs.
− A public record gained a component (`failedAtHop`): a source-incompatible change for code that
  constructs `RouteHealth` directly (only tests did).
