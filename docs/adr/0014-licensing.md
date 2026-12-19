# ADR-0014: Dual licence — CC BY for the idea, PolyForm Noncommercial for the code
* Status: accepted · Date: 2026-12-19 · Decided by Amazing People

## Context
The repository holds two things of different value:
* an **architectural idea and a way of working with AI** (constitution, SPEC, ADRs, findings, TDD
  log, the TLA+ model): the actual outcome;
* **machine-generated code**: experimental, unreviewed, regenerable from the SPEC at any time.

Creative Commons asks not to use its licences for software; source-available software licences give
control without open-source obligations.

## Decision
* Root Markdown, `docs/`, `specs/`: **CC BY 4.0** — the idea should spread, with credit.
* Everything else: **PolyForm Noncommercial 1.0.0** — free for noncommercial use, changes and sharing;
  commercial use needs permission from Amazing People.
* Copyright line and PolyForm `Required Notice`: *Copyright 2026 Amazing People*. `NOTICE` maps paths.
* Contributions are licensed under the licence of the path they touch, with a commercial grant to
  Amazing People (`CONTRIBUTING.md`), so the project can be relicensed later.

## Consequences
+ Commercial control over the code; reach and attribution for the method.
− The code is not "open source" (PolyForm is not OSI-approved); some companies will not touch it.
− Copyright protects expression, not ideas: anyone may implement the architecture independently.
− Protection of AI-generated material is uncertain; rights are licensed to the extent they exist.
− Public GitHub repositories can always be viewed and forked on GitHub, whatever the licence.
