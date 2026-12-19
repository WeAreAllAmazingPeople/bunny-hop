# Contributing

1. Read [CONSTITUTION.md](CONSTITUTION.md): test first, guardrails are part of the build.
2. Every change starts with a failing test. Record surprises in `docs/findings.md`; significant
   decisions get an ADR in `docs/adr/`.
3. Before opening a pull request, run `./mvnw verify` (and `./mvnw verify -Pit` with a broker,
   `PULSE_BROKER_URI=amqp://user:pass@host:5672/%2f`, if you touched messaging).
4. Topology changes: regenerate the golden diagrams with
   `./mvnw -pl pulse-demo test -Dtest=TopologyDiagramsTest -Dpulse.golden.update=true`.
5. Pull requests need one approving review and a green CI matrix.
