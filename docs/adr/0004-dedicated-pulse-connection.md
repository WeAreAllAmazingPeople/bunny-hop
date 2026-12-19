# ADR-0004: Pulse uses its own AMQP connection
* Status: accepted · Date: 2026-12-19

## Context
Sharing the business connection would let a probe flood or a pulse bug affect business flow control,
and would couple pulse's lifecycle to the application's messaging beans.

## Decision
The starter creates one connection named `pulse-<service>` (owned by `PulseAmqpConnection`, which is
deliberately **not** exposing the AMQP `Environment` as a bean so it can never clash with the
application's). Applications may provide their own `ProbeTransport` bean instead.

## Consequences
+ Isolation; clear naming in the broker UI; recovery tested under `close_all_connections` and node restart.
− One extra connection per instance. In-band lanes still prove the *business consumer*, which is what matters; the business *connection* is proven indirectly by business traffic.
