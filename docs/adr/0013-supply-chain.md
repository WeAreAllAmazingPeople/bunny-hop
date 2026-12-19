# ADR-0013: Supply chain — SBOM everywhere, Scorecard-ready repository
* Status: accepted · Date: 2026-12-19

## Decision
* CycloneDX 1.6 SBOM per module at `package`, aggregate in CI, and embedded in the demo application
  so Spring Boot serves it at `/actuator/sbom/application` (tested in `DemoClusterIT`).
* OpenSSF Scorecard workflow publishing results; CodeQL (security-and-quality); dependency review on
  PRs; Dependabot for Maven and Actions.
* Every action pinned to a commit SHA; read-only default token; `harden-runner` in audit mode;
  `persist-credentials: false`; Maven wrapper (script-only, no binary) pinned by SHA-256, verified
  against Apache's published SHA-512; TLA+ tools pinned by SHA-256.
* `SECURITY.md` (private vulnerability reporting), `CONTRIBUTING.md`, Apache-2.0 `LICENSE`.

## Consequences
+ The automatable Scorecard checks are covered from day one (`docs/supply-chain.md`).
− Branch protection, code review enforcement and the Best Practices badge are repository settings and
  must be done by a maintainer. Fuzzing, packaging and signed releases are future work.
− The licence choice (Apache-2.0) must be confirmed by the owner.
