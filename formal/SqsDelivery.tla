--------------------------- MODULE SqsDelivery ---------------------------
EXTENDS Naturals, FiniteSets

CONSTANTS NumMessages, MaxReceipts, LegacyIgnoreFailures

Messages == 1..NumMessages
Receipts == Messages \X (1..MaxReceipts)
Phases == {"unseen", "queued", "processing", "ready", "abandoned", "submitted", "finished"}

VARIABLES queue, phase, processed, attempted, request, result, reportedFailures
vars == <<queue, phase, processed, attempted, request, result, reportedFailures>>

NoRequest == [stage |-> "idle", receipts |-> {}, awaiting |-> FALSE]
Init ==
    /\ queue = [m \in Messages |-> [latest |-> 0, visible |-> TRUE, removed |-> FALSE]]
    /\ phase = [r \in Receipts |-> "unseen"]
    /\ processed = {}
    /\ attempted = {}
    /\ request = NoRequest
    /\ result = [r \in Receipts |-> "none"]
    /\ reportedFailures = {}

Receive(m) ==
    /\ queue[m].visible /\ ~queue[m].removed /\ queue[m].latest < MaxReceipts
    /\ LET next == queue[m].latest + 1 IN
        /\ queue' = [queue EXCEPT ![m].latest = next, ![m].visible = FALSE]
        /\ phase' = [phase EXCEPT ![<<m, next>>] = "queued"]
    /\ UNCHANGED <<processed, attempted, request, result, reportedFailures>>

Expire(m) ==
    /\ ~queue[m].visible /\ ~queue[m].removed
    /\ queue' = [queue EXCEPT ![m].visible = TRUE]
    /\ UNCHANGED <<phase, processed, attempted, request, result, reportedFailures>>

Handoff(r) ==
    /\ phase[r] = "queued"
    /\ phase' = [phase EXCEPT ![r] = "processing"]
    /\ UNCHANGED <<queue, processed, attempted, request, result, reportedFailures>>

ProcessorReturnsSuccess(r) ==
    /\ phase[r] = "processing"
    /\ phase' = [phase EXCEPT ![r] = "ready"]
    /\ processed' = processed \cup {r}
    /\ UNCHANGED <<queue, attempted, request, result, reportedFailures>>

\* A processor failure, or cancellation before submission, performs no delete.
Abandon(r) ==
    /\ phase[r] \in {"queued", "processing", "ready"}
    /\ phase' = [phase EXCEPT ![r] = "abandoned"]
    /\ UNCHANGED <<queue, processed, attempted, request, result, reportedFailures>>

SubmitBatch ==
    /\ request = NoRequest
    /\ \E batch \in SUBSET {r \in Receipts : phase[r] = "ready"} :
        /\ batch # {}
        /\ request' = [stage |-> "pending", receipts |-> batch, awaiting |-> TRUE]
        /\ phase' = [r \in Receipts |-> IF r \in batch THEN "submitted" ELSE phase[r]]
        /\ attempted' = attempted \cup batch
    /\ UNCHANGED <<queue, processed, result, reportedFailures>>

\* HTTP 200 can carry failed entries. A successful stale handle can also be a no-op.
SqsResponds ==
    /\ request.stage = "pending"
    /\ \E succeeded \in SUBSET request.receipts :
        /\ result' = [r \in Receipts |->
                         IF r \in succeeded THEN "ok"
                         ELSE IF r \in request.receipts THEN "failed"
                         ELSE result[r]]
        /\ queue' = [m \in Messages |->
                        IF <<m, queue[m].latest>> \in succeeded
                        THEN [queue[m] EXCEPT !.removed = TRUE, !.visible = FALSE]
                        ELSE queue[m]]
    /\ request' = [request EXCEPT !.stage = "responded"]
    /\ UNCHANGED <<phase, processed, attempted, reportedFailures>>

\* Cancelling the coroutine's wait need not revoke a submitted remote request.
CancelAwait ==
    /\ request.awaiting
    /\ request' = [request EXCEPT !.awaiting = FALSE]
    /\ phase' = [r \in Receipts |->
                    IF r \in request.receipts THEN "abandoned" ELSE phase[r]]
    /\ UNCHANGED <<queue, processed, attempted, result, reportedFailures>>

FinishBatch ==
    /\ request.stage = "responded"
    /\ request' = NoRequest
    /\ IF request.awaiting
       THEN /\ phase' = [r \in Receipts |->
                           IF r \in request.receipts THEN "finished" ELSE phase[r]]
            /\ reportedFailures' =
                   IF LegacyIgnoreFailures THEN reportedFailures
                   ELSE reportedFailures \cup {r \in request.receipts : result[r] = "failed"}
       ELSE UNCHANGED <<phase, reportedFailures>>
    /\ UNCHANGED <<queue, processed, attempted, result>>

Next ==
    \/ \E m \in Messages : Receive(m) \/ Expire(m)
    \/ \E r \in Receipts : Handoff(r) \/ ProcessorReturnsSuccess(r) \/ Abandon(r)
    \/ SubmitBatch \/ SqsResponds \/ CancelAwait \/ FinishBatch

Spec == Init /\ [][Next]_vars

TypeOK ==
    /\ queue \in [Messages -> [latest : 0..MaxReceipts, visible : BOOLEAN, removed : BOOLEAN]]
    /\ phase \in [Receipts -> Phases]
    /\ processed \subseteq Receipts
    /\ attempted \subseteq Receipts
    /\ request \in [stage : {"idle", "pending", "responded"}, receipts : SUBSET Receipts, awaiting : BOOLEAN]
    /\ result \in [Receipts -> {"none", "ok", "failed"}]
    /\ reportedFailures \subseteq Receipts

DeleteOnlyAfterProcessorSuccess == attempted \subseteq processed
ReportedFailuresAreReal ==
    reportedFailures \subseteq {r \in Receipts : phase[r] = "finished" /\ result[r] = "failed"}
NoSilentFailures ==
    {r \in Receipts : phase[r] = "finished" /\ result[r] = "failed"} \subseteq reportedFailures

\* Tempting but false expectations checked by the counterexample configurations.
EffectsAtMostOnce == \A m \in Messages : Cardinality({r \in processed : r[1] = m}) <= 1
SuccessResponseMeansRemoved ==
    \A r \in Receipts : phase[r] = "finished" /\ result[r] = "ok" => queue[r[1]].removed
=============================================================================
