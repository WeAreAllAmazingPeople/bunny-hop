# ADR-0017: Fuzz the probe codec with ClusterFuzzLite
* Status: proposed · Date: 2026-12-22 · Setup only; findings go to their own branches

## Context
`ProbeCodec.decode` reads properties anyone with publish rights can send. ClusterFuzzLite was postponed because
it seemed to need Java 21 and a Maven build inside a container without our cache. Half of that holds.

## Decision
* **No Maven in the container.** `pulse-core` needs one jar (JSpecify), so `build.sh` calls `javac` directly.
  Two downloads, both checked by sha256: that jar and a JDK.
* **Bring our own Java 21.** The images have Java 17, and targets run in a different image than they are built
  in, so a trimmed runtime (95 MB) travels with the target.
* **One target**, `ProbeCodecFuzzer`: decoding never throws, nothing is accepted without our signature, and what
  is accepted survives a round trip. It signs garbage itself; otherwise every input would stop at the HMAC.
* **When:** 2 minutes on pull requests that touch `pulse-core` or the setup, 10 minutes weekly on `main`.
* **Not in `ci-ok`.** Fuzzing is random: it may find an old bug in an unrelated pull request.

## Evidence
| | Result |
|---|---|
| Pull request run in CI | 14.6 million inputs in 2 min; job 3.5 min; no crash |
| Planted bug in CI (throwaway branch) | red 6 s into fuzzing, reproduced, crashing input uploaded |
| Four planted bugs, local rehearsal | 4 of 4 found within 8 s, build included |
| First version of the target | missed 1 of 2 planted bugs while looking green; input generation improved |

**A green fuzz run proves nothing until the target has been seen to fail.** Plant a bug for every new target.

## Consequences
+ A new target is one `*Fuzzer.java` file in `.clusterfuzzlite/`, in the package of the class it fuzzes.
+ Scorecard's Fuzzing check should go from 0 to 10. It only looks for the setup, so the score says little.
− Crashing inputs are public artifacts for 90 days: in a public repository a real finding is disclosed at once.
  Acceptable under `SECURITY.md`; not for a project with users.
− Google's two action images run by mutable tag, and the images are large.
− The JDK version in the Dockerfile must be bumped by hand; Dependabot only sees the base image.
− Not set up: corpus pruning, coverage reports, a storage repository (needs a personal access token).
