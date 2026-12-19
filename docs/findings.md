# Findings log

Surprises, in the order they happened. Each one says what we learned and what changed.

| # | Finding | Consequence |
|---|---|---|
| F-01 | Error Prone 2.54 on JDK 21 refuses to start without `-XDaddTypeAnnotationsToSymbol=true`. | Added to compiler args. A deliberately null-returning canary class proved NullAway now fails the compile. |
| F-02 | Docker Hub is unreachable in the build sandbox, so Testcontainers is not an option here. | Integration tests talk to a broker via `PULSE_BROKER_URI` (default `amqp://guest:guest@localhost:5672/%2f`) and skip cleanly when none is reachable. RabbitMQ 4.2.2 runs from the generic-unix tarball on a source-built Erlang/OTP 27. In CI, point the URI at a Testcontainers/Kubernetes broker. |
| F-03 | **TLC found a livelock**: with only weak fairness on "deliver some receipt", endless duplicates of the hop-1 receipt starve the decisive last-hop receipt, so `EventuallyUp` fails. | Liveness needs **per-message** fairness. In code: a receipt consumer must never be monopolised by duplicates — receipts are de-duplicated *before* processing (O(1) set lookup) and the consumer uses credit-based flow so every queued message is eventually delivered. |
| F-04 | TLC mutants: removing the probe guard breaks `NoBusinessContamination` in 3 steps; accepting receipts of non-pending rounds or unsigned receipts breaks `NoFalseUp`. | These three checks are therefore mandatory and each has a dedicated unit test and a mutation-tested branch. |
