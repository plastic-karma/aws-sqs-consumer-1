------------------------ MODULE ConsumerLifecycle ------------------------
EXTENDS Naturals, FiniteSets, TLC

CONSTANTS NumCallers, Legacy

Callers == 1..NumCallers
Generations == 1..NumCallers
\* Two worker obligations per generation, representing the poller and consumer.
WorkersOf(g) == {NumCallers + 2 * g - 1, NumCallers + 2 * g}
Workers == UNION {WorkersOf(g) : g \in Generations}

(* --algorithm Lifecycle
variables phase = "created",
          generations = 0,
          live = {},
          completed = {},
          handles = [caller \in Callers |-> 0],
          joined = {};

define
    TypeOK ==
        /\ phase \in {"created", "running", "stopping", "stopped"}
        /\ generations \in 0..NumCallers
        /\ live \subseteq Workers
        /\ completed \subseteq Generations
        /\ handles \in [Callers -> 0..NumCallers]
        /\ joined \subseteq Callers

    SingleGeneration == generations <= 1
    SameHandle == Cardinality({handles[c] : c \in Callers} \ {0}) <= 1
    JoinedImpliesNoLiveWorkers ==
        \A c \in joined : handles[c] # 0 => WorkersOf(handles[c]) \cap live = {}
    StoppedImpliesNoLiveWorkers == phase = "stopped" => live = {}

    StopFinishes == (phase = "stopping") ~> (phase = "stopped")
    StoppedIsTerminal == [](phase = "stopped" => [](phase = "stopped"))
end define;

macro requestStop()
begin
    if phase = "created" then
        if ~Legacy then
            completed := {1};
        end if;
        phase := "stopped";
    elsif phase = "running" then
        phase := "stopping";
    end if;
end macro;

process Starter \in Callers
begin
    Start:
        if Legacy then
            if phase \in {"created", "running"} then
                live := live \cup WorkersOf(generations + 1);
                completed := completed \cup {generations + 1};
                handles[self] := generations + 1;
                generations := generations + 1;
                phase := "running";
            end if;
        else
            if phase = "created" then
                live := WorkersOf(1);
                generations := 1;
                phase := "running";
            end if;
            handles[self] := 1;
        end if;
    Join:
        await handles[self] = 0 \/ handles[self] \in completed;
        joined := joined \cup {self};
end process;

process Stopper = 0
begin
    Stop:
        requestStop();
end process;

process Canceller = 3 * NumCallers + 1
begin
    CancelReturnedJob:
        await \E c \in Callers : handles[c] # 0;
        if ~Legacy then
            requestStop();
        end if;
end process;

fair process Worker \in Workers
begin
    Cleanup:
        await phase = "stopping" /\ self \in live;
        live := live \ {self};
        if live = {} then
            if ~Legacy then
                completed := {1};
            end if;
            phase := "stopped";
        end if;
end process;
end algorithm;
*)
\* BEGIN TRANSLATION (chksum(pcal) = "5ce4eda6" /\ chksum(tla) = "a2b35f58")
VARIABLES phase, generations, live, completed, handles, joined, pc

(* define statement *)
TypeOK ==
    /\ phase \in {"created", "running", "stopping", "stopped"}
    /\ generations \in 0..NumCallers
    /\ live \subseteq Workers
    /\ completed \subseteq Generations
    /\ handles \in [Callers -> 0..NumCallers]
    /\ joined \subseteq Callers

SingleGeneration == generations <= 1
SameHandle == Cardinality({handles[c] : c \in Callers} \ {0}) <= 1
JoinedImpliesNoLiveWorkers ==
    \A c \in joined : handles[c] # 0 => WorkersOf(handles[c]) \cap live = {}
StoppedImpliesNoLiveWorkers == phase = "stopped" => live = {}

StopFinishes == (phase = "stopping") ~> (phase = "stopped")
StoppedIsTerminal == [](phase = "stopped" => [](phase = "stopped"))


vars == << phase, generations, live, completed, handles, joined, pc >>

ProcSet == (Callers) \cup {0} \cup {3 * NumCallers + 1} \cup (Workers)

Init == (* Global variables *)
        /\ phase = "created"
        /\ generations = 0
        /\ live = {}
        /\ completed = {}
        /\ handles = [caller \in Callers |-> 0]
        /\ joined = {}
        /\ pc = [self \in ProcSet |-> CASE self \in Callers -> "Start"
                                        [] self = 0 -> "Stop"
                                        [] self = 3 * NumCallers + 1 -> "CancelReturnedJob"
                                        [] self \in Workers -> "Cleanup"]

Start(self) == /\ pc[self] = "Start"
               /\ IF Legacy
                     THEN /\ IF phase \in {"created", "running"}
                                THEN /\ live' = (live \cup WorkersOf(generations + 1))
                                     /\ completed' = (completed \cup {generations + 1})
                                     /\ handles' = [handles EXCEPT ![self] = generations + 1]
                                     /\ generations' = generations + 1
                                     /\ phase' = "running"
                                ELSE /\ TRUE
                                     /\ UNCHANGED << phase, generations, live,
                                                     completed, handles >>
                     ELSE /\ IF phase = "created"
                                THEN /\ live' = WorkersOf(1)
                                     /\ generations' = 1
                                     /\ phase' = "running"
                                ELSE /\ TRUE
                                     /\ UNCHANGED << phase, generations, live >>
                          /\ handles' = [handles EXCEPT ![self] = 1]
                          /\ UNCHANGED completed
               /\ pc' = [pc EXCEPT ![self] = "Join"]
               /\ UNCHANGED joined

Join(self) == /\ pc[self] = "Join"
              /\ handles[self] = 0 \/ handles[self] \in completed
              /\ joined' = (joined \cup {self})
              /\ pc' = [pc EXCEPT ![self] = "Done"]
              /\ UNCHANGED << phase, generations, live, completed, handles >>

Starter(self) == Start(self) \/ Join(self)

Stop == /\ pc[0] = "Stop"
        /\ IF phase = "created"
              THEN /\ IF ~Legacy
                         THEN /\ completed' = {1}
                         ELSE /\ TRUE
                              /\ UNCHANGED completed
                   /\ phase' = "stopped"
              ELSE /\ IF phase = "running"
                         THEN /\ phase' = "stopping"
                         ELSE /\ TRUE
                              /\ phase' = phase
                   /\ UNCHANGED completed
        /\ pc' = [pc EXCEPT ![0] = "Done"]
        /\ UNCHANGED << generations, live, handles, joined >>

Stopper == Stop

CancelReturnedJob == /\ pc[3 * NumCallers + 1] = "CancelReturnedJob"
                     /\ \E c \in Callers : handles[c] # 0
                     /\ IF ~Legacy
                           THEN /\ IF phase = "created"
                                      THEN /\ IF ~Legacy
                                                 THEN /\ completed' = {1}
                                                 ELSE /\ TRUE
                                                      /\ UNCHANGED completed
                                           /\ phase' = "stopped"
                                      ELSE /\ IF phase = "running"
                                                 THEN /\ phase' = "stopping"
                                                 ELSE /\ TRUE
                                                      /\ phase' = phase
                                           /\ UNCHANGED completed
                           ELSE /\ TRUE
                                /\ UNCHANGED << phase, completed >>
                     /\ pc' = [pc EXCEPT ![3 * NumCallers + 1] = "Done"]
                     /\ UNCHANGED << generations, live, handles, joined >>

Canceller == CancelReturnedJob

Cleanup(self) == /\ pc[self] = "Cleanup"
                 /\ phase = "stopping" /\ self \in live
                 /\ live' = live \ {self}
                 /\ IF live' = {}
                       THEN /\ IF ~Legacy
                                  THEN /\ completed' = {1}
                                  ELSE /\ TRUE
                                       /\ UNCHANGED completed
                            /\ phase' = "stopped"
                       ELSE /\ TRUE
                            /\ UNCHANGED << phase, completed >>
                 /\ pc' = [pc EXCEPT ![self] = "Done"]
                 /\ UNCHANGED << generations, handles, joined >>

Worker(self) == Cleanup(self)

(* Allow infinite stuttering to prevent deadlock on termination. *)
Terminating == /\ \A self \in ProcSet: pc[self] = "Done"
               /\ UNCHANGED vars

Next == Stopper \/ Canceller
           \/ (\E self \in Callers: Starter(self))
           \/ (\E self \in Workers: Worker(self))
           \/ Terminating

Spec == /\ Init /\ [][Next]_vars
        /\ \A self \in Workers : WF_vars(Worker(self))

Termination == <>(\A self \in ProcSet: pc[self] = "Done")

\* END TRANSLATION
=============================================================================
