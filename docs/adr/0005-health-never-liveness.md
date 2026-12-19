# ADR-0005: Heartbeat verdicts never drive liveness
* Status: accepted · Date: 2026-12-19

## Context
If a downstream service breaks, restarting every upstream service (liveness failure) amplifies the
outage. Readiness may be appropriate (stop taking traffic you cannot process), liveness never.

## Decision
* Health indicator `pulse` reads cached verdicts only (no broker I/O on the health path, NFR-3).
* Put it in its own group (`heartbeat`); optionally in readiness; never in liveness.
* `DEGRADED` is a custom status mapped to HTTP 200 and ordered `DOWN, OUT_OF_SERVICE, DEGRADED, UNKNOWN, UP`.
* Startup check (LOCAL depth only) modes: `fail-fast`, `readiness` (REFUSING_TRAFFIC until healthy), `log-only`.

## Consequences
+ No restart storms; operators see the truth in `/actuator/health/heartbeat` and `/actuator/pulse`.
− Readiness wiring is a conscious per-service choice.
