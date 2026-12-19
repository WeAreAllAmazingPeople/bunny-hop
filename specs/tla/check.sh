#!/usr/bin/env bash
# Model-checks the protocol and proves each mutant is caught. Needs tla2tools.jar (TLA_JAR).
set -euo pipefail
cd "$(dirname "$0")"
JAR="${TLA_JAR:-/opt/tools/tla2tools.jar}"
run() { java -XX:+UseParallelGC -cp "$JAR" tlc2.TLC -deadlock -workers auto -config "$1.cfg" PulseProtocol.tla > "results/tlc-$1.out" 2>&1 || true; }
mkdir -p results
run PulseProtocol
grep -q "No error has been found" results/tlc-PulseProtocol.out || { echo "FAIL: real model"; exit 1; }
for m in Mutant_Unguarded Mutant_AcceptStale Mutant_NoSignature; do
  run "$m"
  grep -q "is violated" "results/tlc-$m.out" || { echo "FAIL: mutant $m survived"; exit 1; }
  echo "mutant $m: caught"
done
rm -rf states ./*TTrace*
echo "TLA+ OK: invariants + liveness hold; all mutants caught"
