# ADR-0006: Probes and receipts are HMAC-SHA256 signed
* Status: accepted · Date: 2026-12-19

## Context
A forged or stale receipt could make a broken route look UP (TLC mutant `Mutant_NoSignature` breaks
`NoFalseUp` in a handful of steps).

## Decision
Sign the canonical form (sorted `x-pulse-*` properties) with a shared key (≥ 32 chars, refused
otherwise); verify in constant time. Receipts count only for **pending** probes of this instance with
matching route, origin and send time (I-SAFE-3).

## Consequences
+ No false UP from forged, replayed or foreign receipts (property test `relaysWithTheWrongKeyCanNeverMakeARouteUp`).
− Key distribution and rotation are operational concerns (rotate by deploying a dual-key verifier; not built yet).
