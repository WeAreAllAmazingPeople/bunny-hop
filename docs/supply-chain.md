# Supply chain and OpenSSF Scorecard

The foundation for a good [OpenSSF Scorecard](https://scorecard.dev) result is in the repository.
Some checks can only be satisfied by repository settings or by people; those are marked **manual**.

| Scorecard check | Status | Where |
|---|---|---|
| Binary-Artifacts | ready | no jars committed; Maven wrapper is script-only, TLA+ tools fetched in CI |
| Branch-Protection | done (owner), 3/10 | ruleset on `main`: require a PR; the one required CI check is the `ci-ok` gate (source: GitHub Actions), never the versioned matrix checks (F-34); no force push, no deletion. **3/10 accepted:** the check is tiered and tier 2 requires an approving reviewer; with one maintainer by choice (see Code-Review) up-to-date branches or CODEOWNERS would not count |
| CI-Tests | ready | `.github/workflows/ci.yml`: outer versions on every PR, full matrix on `main` and nightly |
| CII-Best-Practices | registered (owner) | [bestpractices.dev project 18424](https://www.bestpractices.dev/projects/18424), OpenSSF Baseline badge in the README. Scorecard counts in progress = 2, passing = 5 |
| Code-Review | 0/10, **accepted** | decision by the owner: one maintainer, who merges their own PRs (GitHub does not allow approving your own PR). No second maintainer will be recruited just to raise the score: the posture stays honest for an experiment |
| Contributors | organic | — |
| Dangerous-Workflow | ready | no `pull_request_target`, no untrusted input in `run:` |
| Dependency-Update-Tool | ready | `.github/dependabot.yml` (Maven + Actions, grouped) |
| Fuzzing | ready | ClusterFuzzLite fuzzes `ProbeCodec.decode` for 2 minutes on PRs that touch `pulse-core`, and 10 minutes weekly ([ADR-0017](adr/0017-clusterfuzzlite.md)). Scorecard only checks that the setup *exists*, not what it finds or covers |
| License | ready | `LICENSE` (PolyForm Noncommercial 1.0.0, code), `LICENSE-DOCS` (CC BY 4.0, docs), `NOTICE`; ADR-0014. Scorecard only checks that a licence file exists |
| Maintained | organic | — |
| Packaging | not yet | add a release workflow publishing to Maven Central |
| Pinned-Dependencies | mostly | every action pinned by SHA; Maven wrapper pinned by SHA-256; TLA+ jar by SHA-256. Service images `rabbitmq:4.x` use tags so the matrix can follow patch releases. The fuzzing base image is pinned by digest, but the two ClusterFuzzLite actions run Google's images by tag (`:v1`), which pinning the action does not fix |
| SAST | ready | CodeQL (security-and-quality): `ci.yml` calls `codeql.yml` after the cache warm-up on every push and PR; `codeql.yml` also runs weekly on its own (F-37). Plus Error Prone and SpotBugs |
| Security-Policy | ready | `SECURITY.md` states plainly that issues will not be fixed, and links the private vulnerability reporting form (enabled) |
| Signed-Releases | not yet | sign release artifacts and SBOMs (Sigstore) in the future release workflow |
| Token-Permissions | ready | every workflow defaults to read-only; write scopes only per job where needed |
| Vulnerabilities | ready | Dependabot alerts + `dependency-review.yml` on PRs |
| Webhooks | n/a | — |

## SBOM

* Every module attaches a CycloneDX 1.6 SBOM at `package` (`target/bom.json`, `target/bom.xml`).
* The whole project: `./mvnw org.cyclonedx:cyclonedx-maven-plugin:makeAggregateBom` → `target/bom.json`
  (uploaded by CI as artifact `sbom-cyclonedx`, kept 90 days).
* The demo application embeds its SBOM at `META-INF/sbom/application.cdx.json`; Spring Boot serves it at
  `/actuator/sbom/application`, so a running service can say exactly what it is made of.

## Runner hardening

Every job starts with `step-security/harden-runner` in `audit` mode. After a few green runs, switch it
to `egress-policy: block` with the allow-list it reports.
