# Security policy

## Supported versions

| Version | Supported |
|---|---|
| 0.1.x (main) | yes |

rabbit-pulse is tested against JDK 21, 25 and 27, Spring Boot 4.1 and 4.2, and RabbitMQ 4.3 and 4.4
(see `.github/workflows/ci.yml`).

## Reporting a vulnerability

**Please do not open a public issue.** Use GitHub's private vulnerability reporting
(*Security → Report a vulnerability*) on this repository. Include the affected version, a
description, and steps or a test that reproduces it.

We aim to acknowledge a report within 3 working days and to agree on a fix and disclosure date
within 14 days. Credit is given in the release notes unless you prefer otherwise.

## Security-relevant design

* Probes and receipts are HMAC-SHA256 signed with a shared key of at least 32 characters
  (ADR-0006). Treat `pulse.signing-key` as a secret; never commit it.
* The library declares only `pulse.*` queues and streams and never consumes a business queue
  (Constitution I.2, ADR-0003).
* The actuator endpoints `pulse` (POST runs checks) and `pulsetopology` (reveals topology) should be
  exposed only on a management port behind authentication.
* Every build produces a CycloneDX SBOM; the demo serves its own at `/actuator/sbom/application`.
