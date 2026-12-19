# ADR-0010: Topology as shared configuration; roles are derived
* Status: accepted · Date: 2026-12-19

## Decision
All services load the same `pulse.routes` (e.g. from a config server). Each knows only its own name and
derives: routes it originates, hops it relays, endpoints it touches, in-band queues it must guard.
`Topology` validates on construction (unique ids, one kind and one lane per endpoint, one consuming
service per queue, no shadow on fanout/headers, reserved prefixes) — invalid topologies cannot exist.

## Consequences
+ One reviewed source of truth for "what talks to what"; it doubles as living architecture documentation.
− Topology changes require config rollout to all participants of a route.
