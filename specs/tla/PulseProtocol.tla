--------------------------- MODULE PulseProtocol ---------------------------
(***************************************************************************)
(* Formal model of the rabbit-pulse probe / receipt protocol.               *)
(*                                                                         *)
(* One origin sends probe rounds along a route of `Hops` hops. The consumer *)
(* of each hop (a relay) sends a signed receipt back to the origin and       *)
(* forwards the probe to the next hop. The network may lose (bounded),      *)
(* duplicate and reorder messages; an adversary may inject forged receipts. *)
(* One hop may be permanently broken (chosen at Init).                      *)
(*                                                                         *)
(* Maps to SPEC section 6:                                                  *)
(*   I-SAFE-1 NoBusinessContamination   I-SAFE-2/3 NoFalseUp               *)
(*   I-LIVE-1 EventuallyUp              I-LIVE-2 EventuallyDown            *)
(*                                                                         *)
(* Mutation switches (to prove the model can fail):                        *)
(*   Guarded = FALSE    -> in-band consumer without probe guard            *)
(*   CheckPending = FALSE -> tracker accepts receipts of any round         *)
(*   CheckSignature = FALSE -> tracker accepts forged receipts             *)
(***************************************************************************)
EXTENDS Naturals, FiniteSets

CONSTANTS Hops, MaxRounds, Threshold, LossBudget, ForgeBudget,
          Guarded, CheckPending, CheckSignature

ASSUME Hops \in Nat \ {0} /\ MaxRounds \in Nat \ {0} /\ Threshold \in Nat \ {0}

HopIds   == 1..Hops
Rounds   == 1..MaxRounds
Verdicts == {"UNKNOWN", "UP", "DEGRADED", "DOWN"}

Probe(r, h)        == [kind |-> "probe",   r |-> r, hop |-> h, sig |-> TRUE]
Receipt(r, h, s)   == [kind |-> "receipt", r |-> r, hop |-> h, sig |-> s]

VARIABLES
  round,         \* last round sent (0 = none yet)
  pending,       \* round currently in flight at the origin (0 = none)
  receipts,      \* hops that receipted the pending round
  net,           \* messages in flight (a set: duplicates are "delivery without removal")
  verdict,
  failures,      \* consecutive failed rounds
  lastUp,        \* round that produced the latest UP (0 = none)
  completed,     \* ground truth: rounds whose probe really reached the last relay
  failed,        \* rounds the origin declared failed
  businessSaw,   \* ground truth: did a business handler ever process a probe?
  brokenHop,     \* 0 = all healthy, otherwise this hop never delivers
  lost, forged   \* budgets used

vars == <<round, pending, receipts, net, verdict, failures, lastUp,
          completed, failed, businessSaw, brokenHop, lost, forged>>

TypeOK ==
  /\ round \in 0..MaxRounds /\ pending \in 0..MaxRounds
  /\ receipts \subseteq HopIds
  /\ verdict \in Verdicts
  /\ failures \in 0..MaxRounds
  /\ completed \subseteq Rounds /\ failed \subseteq Rounds
  /\ businessSaw \in BOOLEAN
  /\ brokenHop \in 0..Hops

Init ==
  /\ round = 0 /\ pending = 0 /\ receipts = {} /\ net = {}
  /\ verdict = "UNKNOWN" /\ failures = 0 /\ lastUp = 0
  /\ completed = {} /\ failed = {} /\ businessSaw = FALSE
  /\ brokenHop \in 0..Hops
  /\ lost = 0 /\ forged = 0

(* FR-3.2: at most one probe per route in flight *)
Send ==
  /\ pending = 0 /\ round < MaxRounds
  /\ round' = round + 1 /\ pending' = round + 1 /\ receipts' = {}
  /\ net' = net \cup {Probe(round + 1, 1)}
  /\ UNCHANGED <<verdict, failures, lastUp, completed, failed, businessSaw, brokenHop, lost, forged>>

(* The consumer of hop h gets the probe. keep = TRUE models a duplicate delivery. *)
RelayStep(m, keep) ==
  /\ m \in net /\ m.kind = "probe" /\ m.hop # brokenHop
  /\ LET rest == IF keep THEN net ELSE net \ {m} IN
     IF Guarded
     THEN /\ net' = rest \cup {Receipt(m.r, m.hop, TRUE)}
                         \cup (IF m.hop < Hops THEN {Probe(m.r, m.hop + 1)} ELSE {})
          /\ completed' = IF m.hop = Hops THEN completed \cup {m.r} ELSE completed
          /\ UNCHANGED businessSaw
     ELSE (* unguarded in-band consumer: the probe falls into business code *)
          /\ net' = rest
          /\ businessSaw' = TRUE
          /\ UNCHANGED completed
  /\ UNCHANGED <<round, pending, receipts, verdict, failures, lastUp, failed, brokenHop, lost, forged>>

Relay     == \E m \in net : RelayStep(m, FALSE)
Duplicate == \E m \in net : RelayStep(m, TRUE)

Accepts(m) ==
  /\ (CheckSignature => m.sig)
  /\ (CheckPending => (pending # 0 /\ m.r = pending))

ReceiveOne(m) ==
    /\ m \in net /\ m.kind = "receipt"
    /\ net' = net \ {m}
    /\ IF Accepts(m)
       THEN IF m.hop = Hops
            THEN /\ verdict' = "UP" /\ failures' = 0 /\ lastUp' = m.r
                 /\ pending' = 0 /\ receipts' = {}
            ELSE /\ receipts' = receipts \cup {m.hop}
                 /\ UNCHANGED <<verdict, failures, lastUp, pending>>
       ELSE UNCHANGED <<verdict, failures, lastUp, pending, receipts>>
    /\ UNCHANGED <<round, completed, failed, businessSaw, brokenHop, lost, forged>>

ReceiveReceipt == \E m \in net : ReceiveOne(m)

(* A deliverable message of the pending round still exists: a perfect timeout  *)
(* does not fire while the round can still complete.                          *)
InFlight == \E m \in net : m.r = pending /\ m.sig /\ ~(m.kind = "probe" /\ m.hop = brokenHop)

Timeout ==
  /\ pending # 0 /\ ~InFlight
  /\ failures' = IF failures < MaxRounds THEN failures + 1 ELSE failures
  /\ verdict' = IF failures + 1 >= Threshold THEN "DOWN" ELSE "DEGRADED"
  /\ failed' = failed \cup {pending}
  /\ pending' = 0 /\ receipts' = {}
  /\ UNCHANGED <<round, net, lastUp, completed, businessSaw, brokenHop, lost, forged>>

Lose ==
  /\ lost < LossBudget
  /\ \E m \in net : net' = net \ {m}
  /\ lost' = lost + 1
  /\ UNCHANGED <<round, pending, receipts, verdict, failures, lastUp, completed, failed, businessSaw, brokenHop, forged>>

Forge ==
  /\ forged < ForgeBudget
  /\ \E r \in Rounds, h \in HopIds : net' = net \cup {Receipt(r, h, FALSE)}
  /\ forged' = forged + 1
  /\ UNCHANGED <<round, pending, receipts, verdict, failures, lastUp, completed, failed, businessSaw, brokenHop, lost>>

Next == Send \/ Relay \/ Duplicate \/ ReceiveReceipt \/ Timeout \/ Lose \/ Forge

(* Per-message fairness: a message that stays in flight is eventually delivered.   *)
(* Weak fairness on "deliver SOME message" is not enough: TLC found a livelock where *)
(* duplicates of the hop-1 receipt are delivered forever and the decisive last-hop   *)
(* receipt starves (docs/findings.md F-03).                                         *)
Fairness ==
  /\ WF_vars(Send) /\ WF_vars(Timeout)
  /\ \A r \in Rounds, h \in HopIds :
       /\ WF_vars(RelayStep(Probe(r, h), FALSE))
       /\ WF_vars(ReceiveOne(Receipt(r, h, TRUE)))

Spec == Init /\ [][Next]_vars /\ Fairness

---------------------------------------------------------------------------
(* I-SAFE-1 *)
NoBusinessContamination == ~businessSaw

(* I-SAFE-2 + I-SAFE-3: UP is backed by a genuinely completed round, and no  *)
(* round decided after it has failed (UP is the freshest decided result).    *)
NoFalseUp ==
  verdict = "UP" => /\ lastUp \in completed
                    /\ \A f \in failed : f < lastUp

(* I-LIVE-1: healthy route with bounded loss eventually reports UP *)
EventuallyUp == (brokenHop = 0) => <>(verdict = "UP")

(* I-LIVE-2: permanently broken hop eventually reports DOWN, and stays DOWN *)
EventuallyDown == (brokenHop # 0) => <>[](verdict = "DOWN")
=============================================================================
