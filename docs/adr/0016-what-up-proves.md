# ADR-0016: What UP proves, and what it admits it does not
* Status: accepted · Date: 2026-12-21 · Amends ADR-0003 and SPEC FR-4.5

## Context
A second review broke the business path on a real broker and watched the light. With the binding to
`payments.q` removed, or its consumer closed, orders stopped arriving and `order-flow` stayed UP: a shadow
probe only travels *next to* the business queue. 310 tests, 98.6 % mutation score and the TLA+ model had
not noticed, because all of them checked the probe's own path. One unit test even asserted the false UP.
The same review found probes in a business queue bound with `#`.

## Decision
1. **A shadow hop vouches only for a hop that works.** Before sending its receipt, the relay asks the broker
   whether the business queue exists and has a consumer. If not: no receipt, no forward.
2. **UP lists its gaps**: "ok in 12 ms; not proven: routing orders.x -> payments.q, business reader of
   shipping.s". The RabbitMQ AMQP 1.0 client cannot list bindings, and a stream's readers cannot be told
   apart from the library's own, so neither can be checked.
3. **Only direct exchanges carry shadow and local probes.** No key is safe from a `#` binding, so a leak is
   made impossible rather than documented.

## Alternatives
* Refuse shadow on topic exchanges: safe, but forces a guard on every consumer behind one.
* Read bindings through the HTTP management API: another endpoint, port and set of credentials.
* Re-declare the business binding to prove it: would silently change business topology.

## Consequences
+ A dead business consumer turns the route red within the failure threshold; its LOCAL check names it.
+ Contamination through topic, fanout and headers exchanges cannot happen outside the in-band lane.
− Shadow no longer exercises a topic exchange: a missing one shows up only on the in-band lane.
− One queue inspection per shadow hop and probe.
− `fail-fast` refuses to start if a consumed queue has no consumer yet; use `readiness` for late consumers.
