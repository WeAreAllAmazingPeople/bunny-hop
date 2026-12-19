# TDD log

Red → green evidence per task. "Red" is the first failing run of the new tests (usually a
compile failure because the production type does not exist yet, then an assertion failure).

| Task | Red | Green | Refactor |
|---|---|---|---|
| T0 guardrails | Canary class `return null;` in a `@NullMarked` package → `[NullAway] returning @Nullable expression` build failure | Canary removed, compile clean | — |
| T1 TLA+ | `EventuallyUp` violated (livelock, F-03); 3 mutant configs violate their invariant | 231,307 distinct states, all invariants + liveness hold; mutants caught | Fairness rewritten per message |
