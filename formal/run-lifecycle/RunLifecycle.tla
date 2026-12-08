---------------------------- MODULE RunLifecycle ----------------------------
(***************************************************************************)
(* The life of traced OpMode runs across three threads:                    *)
(*   - the SDK event-loop thread, calling Session.onOpModePreInit,         *)
(*     onOpModePreStart and onOpModePostStop, which call Run.begin,        *)
(*     Run.start and Run.stop;                                             *)
(*   - the team's OpMode code, recording through Recorder;                 *)
(*   - one TraceWriter thread per run ("Tracer-writer").                   *)
(* Each action names the Java method it mirrors. One action is one step    *)
(* that no other thread can split: a synchronized (lock) block of          *)
(* Recorder, one volatile write, or one stretch of writer-thread work.     *)
(* Source: src/main/java/org/ftcagentkit/tracer/, sync commit in           *)
(* .claude/skills/run-lifecycle/SKILL.md.                                  *)
(***************************************************************************)
EXTENDS Naturals, Sequences, FiniteSets, TLC

CONSTANTS
    N,        \* OpMode runs the SDK inits, one after another
    Cap,      \* Recorder batch capacity (Session.BATCH_CAPACITY on the hub)
    TeamRecs, \* records the team's code makes per run (at most 3)
    Pads,     \* records the writer's gamepad sampler makes per run
    FailAt    \* steps that may throw: a subset of FailPoints

FailPoints == {"Run.begin", "TraceFiles.next", "open", "drain", "finish"}
ASSUME N \in 1..3 /\ Cap \in 1..4 /\ TeamRecs \in 0..3 /\ Pads \in 0..2 /\ FailAt \subseteq FailPoints

Runs == 1..N
TeamIds == <<"team1", "team2", "team3">>
PadIds == <<"pad1", "pad2">>
Max(S) == CHOOSE x \in S : \A y \in S : y <= x
Range(s) == {s[i] : i \in DOMAIN s}

VARIABLES
    \* SDK event-loop thread and Session fields
    sdkRun,        \* the OpMode the SDK is on, 0 before the first init
    sdkPhase,      \* "out" | "preinit" | "inited" | "started" | "poststop" | "stopped"
    sessionRun,    \* Session.run (0 = null)
    untraced,      \* Session.untraced (0 = null)
    current,       \* Run.current (0 = null)
    stopPc,        \* progress of Run.stop(r): "no" | "rec" | "acc" | "req" | "done"
    stopIssued,    \* ghost: the SDK has stopped OpMode r, or inited the next one
    \* Recorder, one per run
    accepting,     \* Recorder.accepting
    active,        \* Recorder.active batch, as the records in it
    dropped,       \* Recorder.dropped
    lockHeld,      \* writer r holds Recorder r's lock between steps
    accepted,      \* ghost: every record that went into a batch
    \* TraceWriter, one per run
    wpc,           \* where writer r is; "none" = no writer (run not traced)
    stopRequested, \* TraceWriter.stopRequested
    stopping,      \* the local "stopping" in TraceWriter.run
    inflight,      \* the batch drain() is processing
    processed,     \* ghost: records the writer counted into #summary
    wDropped,      \* TraceWriter.dropped, copied from the batch at swap
    wFailed,       \* writer r took the failure path
    chosen,        \* run number TraceFiles.next picked for writer r (0 = none yet)
    files,         \* run numbers of Trace files on disk
    stopLines,     \* "stop run=..." logcat lines for OpMode r
    \* bounds on the team's and the gamepad sampler's records
    teamLeft,
    padLeft,
    step           \* label of the last step, for the counterexample; not in VIEW

vars == <<sdkRun, sdkPhase, sessionRun, untraced, current, stopPc, stopIssued,
          accepting, active, dropped, lockHeld, accepted,
          wpc, stopRequested, stopping, inflight, processed, wDropped, wFailed,
          chosen, files, stopLines, teamLeft, padLeft, step>>

View == <<sdkRun, sdkPhase, sessionRun, untraced, current, stopPc, stopIssued,
          accepting, active, dropped, lockHeld, accepted,
          wpc, stopRequested, stopping, inflight, processed, wDropped, wFailed,
          chosen, files, stopLines, teamLeft, padLeft>>

sdkVars == <<sdkRun, sdkPhase, sessionRun, untraced, current, stopPc, stopIssued>>
recVars == <<accepting, active, dropped, lockHeld, accepted>>
wVars   == <<wpc, stopRequested, stopping, inflight, processed, wDropped, wFailed, chosen, files>>

Init ==
    /\ sdkRun = 0
    /\ sdkPhase = "out"
    /\ sessionRun = 0
    /\ untraced = 0
    /\ current = 0
    /\ stopPc = [r \in Runs |-> "no"]
    /\ stopIssued = [r \in Runs |-> FALSE]
    /\ accepting = [r \in Runs |-> TRUE]
    /\ active = [r \in Runs |-> <<>>]
    /\ dropped = [r \in Runs |-> 0]
    /\ lockHeld = [r \in Runs |-> FALSE]
    /\ accepted = [r \in Runs |-> {}]
    /\ wpc = [r \in Runs |-> "none"]
    /\ stopRequested = [r \in Runs |-> FALSE]
    /\ stopping = [r \in Runs |-> FALSE]
    /\ inflight = [r \in Runs |-> <<>>]
    /\ processed = [r \in Runs |-> {}]
    /\ wDropped = [r \in Runs |-> 0]
    /\ wFailed = [r \in Runs |-> FALSE]
    /\ chosen = [r \in Runs |-> 0]
    /\ files = {}
    /\ stopLines = [r \in Runs |-> 0]
    /\ teamLeft = [r \in Runs |-> TeamRecs]
    /\ padLeft = [r \in Runs |-> Pads]
    /\ step = "start"

(* Recorder.appendLocked, called inside synchronized (lock). Callers check ~lockHeld[r]. *)
Record(r, rec) ==
    IF ~accepting[r]
    THEN UNCHANGED <<active, dropped, accepted>>
    ELSE IF Len(active[r]) < Cap
         THEN /\ active' = [active EXCEPT ![r] = Append(@, rec)]
              /\ accepted' = [accepted EXCEPT ![r] = @ \cup {rec}]
              /\ UNCHANGED dropped
         ELSE /\ dropped' = [dropped EXCEPT ![r] = @ + 1]
              /\ UNCHANGED <<active, accepted>>

StopInProgress == \E r \in Runs : stopPc[r] \in {"rec", "acc", "req"}

-----------------------------------------------------------------------------
(* SDK event-loop thread. Session methods are synchronized, so one runs at a time. *)

(* Session.onOpModePreInit, first lines: untraced = null. When the SDK was still  *)
(* on an OpMode it never stopped (event loop recreated), that OpMode is over now. *)
SdkPreInit ==
    /\ sdkPhase \in {"out", "inited", "started", "stopped"}
    /\ sdkRun < N
    /\ ~StopInProgress
    /\ stopIssued' = IF sdkPhase \in {"inited", "started"}
                     THEN [stopIssued EXCEPT ![sdkRun] = TRUE] ELSE stopIssued
    /\ sdkRun' = sdkRun + 1
    /\ sdkPhase' = "preinit"
    /\ untraced' = 0
    /\ step' = "SDK inits OpMode " \o ToString(sdkRun + 1)
                              \o " (Session.onOpModePreInit)"
    /\ UNCHANGED <<sessionRun, current, stopPc, recVars, wVars, stopLines, teamLeft, padLeft>>

(* Session.close(): if (run != null && Run.current == run) run.stop(). *)
SessionClose ==
    /\ sdkPhase = "preinit"
    /\ sessionRun # 0 /\ current = sessionRun /\ stopPc[sessionRun] = "no"
    /\ stopPc' = [stopPc EXCEPT ![sessionRun] = "rec"]
    /\ step' = "Session.close() stops run " \o ToString(sessionRun) \o ", left open"
    /\ UNCHANGED <<sdkRun, sdkPhase, sessionRun, untraced, current, stopIssued,
                   recVars, wVars, stopLines, teamLeft, padLeft>>

(* Run.begin: records init, writer.start(), then Run.current = run. It throws only *)
(* before writer.start(); then Session logs "not tracing this run".               *)
RunBegin ==
    LET r == sdkRun IN
    /\ sdkPhase = "preinit"
    /\ ~StopInProgress
    /\ ~(sessionRun # 0 /\ current = sessionRun)
    /\ sdkPhase' = "inited"
    /\ \/ /\ ~lockHeld[r]
          /\ Record(r, "init")
          /\ sessionRun' = r
          /\ current' = r
          /\ wpc' = [wpc EXCEPT ![r] = "list"]
          /\ step' = "Run.begin(" \o ToString(r) \o ") records init and starts writer "
                     \o ToString(r)
          /\ UNCHANGED <<untraced, accepting, lockHeld>>
       \/ /\ "Run.begin" \in FailAt
          /\ sessionRun' = 0
          /\ untraced' = r
          /\ step' = "Run.begin(" \o ToString(r) \o ") throws; run " \o ToString(r)
                     \o " is untraced"
          /\ UNCHANGED <<current, recVars, wpc>>
    /\ UNCHANGED <<sdkRun, stopPc, stopIssued, stopRequested, stopping, inflight,
                   processed, wDropped, wFailed, chosen, files, stopLines, teamLeft, padLeft>>

(* Session.onOpModePreStart -> Run.start: records start. *)
SdkPreStart ==
    LET r == sdkRun IN
    /\ sdkPhase = "inited"
    /\ sdkPhase' = "started"
    /\ IF sessionRun = r
       THEN ~lockHeld[r] /\ Record(r, "start")
       ELSE UNCHANGED <<active, dropped, accepted>>
    /\ step' = "SDK starts OpMode " \o ToString(r) \o " (Run.start records start)"
    /\ UNCHANGED <<sdkRun, sessionRun, untraced, current, stopPc, stopIssued,
                   accepting, lockHeld, wVars, stopLines, teamLeft, padLeft>>

(* Session.onOpModePostStop: run.stop() for a traced run; for an untraced run, *)
(* the failed stop line.                                                       *)
SdkPostStop ==
    LET r == sdkRun IN
    /\ sdkPhase \in {"inited", "started"}
    /\ stopIssued' = [stopIssued EXCEPT ![r] = TRUE]
    /\ IF sessionRun = r
       THEN /\ stopPc' = [stopPc EXCEPT ![r] = "rec"]
            /\ sdkPhase' = "poststop"
            /\ UNCHANGED <<untraced, stopLines>>
       ELSE IF untraced = r
       THEN /\ untraced' = 0
            /\ stopLines' = [stopLines EXCEPT ![r] = @ + 1]
            /\ sdkPhase' = "stopped"
            /\ UNCHANGED stopPc
       ELSE /\ sdkPhase' = "stopped"
            /\ UNCHANGED <<untraced, stopLines, stopPc>>
    /\ step' = "SDK stops OpMode " \o ToString(r) \o " (Session.onOpModePostStop)"
    /\ UNCHANGED <<sdkRun, sessionRun, current, recVars, wVars, teamLeft, padLeft>>

(* Run.stop, in its order: recorder.text(STOP); recorder.stopAccepting();     *)
(* Run.current = null; restore fields; writer.requestStop().                 *)
StopRecord(r) ==
    /\ stopPc[r] = "rec"
    /\ ~lockHeld[r]
    /\ Record(r, "stop")
    /\ stopPc' = [stopPc EXCEPT ![r] = "acc"]
    /\ step' = "Run.stop(" \o ToString(r) \o ") records stop"
    /\ UNCHANGED <<sdkRun, sdkPhase, sessionRun, untraced, current, stopIssued,
                   accepting, lockHeld, wVars, stopLines, teamLeft, padLeft>>

StopAccepting(r) ==
    /\ stopPc[r] = "acc"
    /\ accepting' = [accepting EXCEPT ![r] = FALSE]
    /\ current' = IF current = r THEN 0 ELSE current
    /\ stopPc' = [stopPc EXCEPT ![r] = "req"]
    /\ step' = "Run.stop(" \o ToString(r) \o ") calls recorder.stopAccepting()"
    /\ UNCHANGED <<sdkRun, sdkPhase, sessionRun, untraced, stopIssued,
                   active, dropped, lockHeld, accepted, wVars, stopLines, teamLeft, padLeft>>

StopRequest(r) ==
    /\ stopPc[r] = "req"
    /\ stopRequested' = [stopRequested EXCEPT ![r] = TRUE]
    /\ stopPc' = [stopPc EXCEPT ![r] = "done"]
    /\ sdkPhase' = IF sdkPhase = "poststop" THEN "stopped" ELSE sdkPhase
    /\ step' = "Run.stop(" \o ToString(r) \o ") calls writer.requestStop()"
    /\ UNCHANGED <<sdkRun, sessionRun, untraced, current, stopIssued, recVars,
                   wpc, stopping, inflight, processed, wDropped, wFailed, chosen, files,
                   stopLines, teamLeft, padLeft>>

-----------------------------------------------------------------------------
(* The team's code: a device command, telemetry or Tracer.log, any time after *)
(* the run began, also after stop. Recorder.num / text / telemetry / log.     *)
TeamRecord(r) ==
    /\ wpc[r] # "none"
    /\ teamLeft[r] > 0
    /\ ~lockHeld[r]
    /\ Record(r, TeamIds[teamLeft[r]])
    /\ teamLeft' = [teamLeft EXCEPT ![r] = @ - 1]
    /\ step' = "team code of run " \o ToString(r) \o " records " \o TeamIds[teamLeft[r]]
               \o (IF ~accepting[r] THEN " (ignored, not accepting)"
                   ELSE IF Len(active[r]) >= Cap THEN " (batch full, counted in dropped)" ELSE "")
    /\ UNCHANGED <<sdkVars, accepting, lockHeld, wVars, stopLines, padLeft>>

-----------------------------------------------------------------------------
(* TraceWriter.run on thread Tracer-writer of run r. *)

(* The catch block: recorder.stopAccepting(), warn, close, then awaitStopRequest(). *)
Fail(r, where) ==
    /\ where \in FailAt
    /\ accepting' = [accepting EXCEPT ![r] = FALSE]
    /\ wFailed' = [wFailed EXCEPT ![r] = TRUE]
    /\ wpc' = [wpc EXCEPT ![r] = "failwait"]
    /\ lockHeld' = [lockHeld EXCEPT ![r] = FALSE]
    /\ step' = "writer " \o ToString(r) \o " fails in " \o where \o " (writer failed warning)"
    /\ UNCHANGED <<active, dropped, accepted, stopRequested, stopping, inflight, processed,
                   wDropped, chosen, files>>

(* open() -> TraceFiles.next: lists the folder and picks one more than the highest run. *)
WList(r) ==
    /\ wpc[r] = "list"
    /\ \/ /\ chosen' = [chosen EXCEPT ![r] = IF files = {} THEN 1 ELSE Max(files) + 1]
          /\ wpc' = [wpc EXCEPT ![r] = "create"]
          /\ step' = "writer " \o ToString(r) \o " (TraceFiles.next) lists the folder and picks run "
                     \o ToString(IF files = {} THEN 1 ELSE Max(files) + 1)
          /\ UNCHANGED <<recVars, stopRequested, stopping, inflight, processed, wDropped, wFailed, files>>
       \/ Fail(r, "TraceFiles.next")
    /\ UNCHANGED <<sdkVars, stopLines, teamLeft, padLeft>>

(* open(): new FileOutputStream(o.file), header, "init run=" line. *)
WCreate(r) ==
    /\ wpc[r] = "create"
    /\ \/ /\ files' = files \cup {chosen[r]}
          /\ wpc' = [wpc EXCEPT ![r] = "tick"]
          /\ step' = "writer " \o ToString(r) \o " creates the Trace file of run " \o ToString(chosen[r])
          /\ UNCHANGED <<recVars, stopRequested, stopping, inflight, processed, wDropped, wFailed, chosen>>
       \/ Fail(r, "open")
    /\ UNCHANGED <<sdkVars, stopLines, teamLeft, padLeft>>

(* Loop top: boolean stopping = stopRequested. *)
WReadStop(r) ==
    /\ wpc[r] = "tick"
    /\ stopping' = [stopping EXCEPT ![r] = stopRequested[r]]
    /\ wpc' = [wpc EXCEPT ![r] = "sample"]
    /\ step' = "writer " \o ToString(r) \o " reads stopRequested = "
               \o (IF stopRequested[r] THEN "true" ELSE "false")
    /\ UNCHANGED <<sdkVars, recVars, stopRequested, inflight, processed, wDropped, wFailed,
                   chosen, files, stopLines, teamLeft, padLeft>>

(* gamepads.sample() records changed fields, then drain on stop or every fifth *)
(* tick, else Thread.sleep(TICK_MS).                                           *)
WSample(r) ==
    /\ wpc[r] = "sample"
    /\ ~lockHeld[r]
    /\ \/ /\ padLeft[r] > 0
          /\ Record(r, PadIds[padLeft[r]])
          /\ padLeft' = [padLeft EXCEPT ![r] = @ - 1]
       \/ UNCHANGED <<active, dropped, accepted, padLeft>>
    /\ \E next \in (IF stopping[r] THEN {"swap"} ELSE {"swap", "tick"}) :
          /\ wpc' = [wpc EXCEPT ![r] = next]
          /\ step' = "writer " \o ToString(r) \o " samples gamepads"
                     \o (IF padLeft'[r] # padLeft[r] THEN " (records pad)" ELSE "")
                     \o (IF next = "swap" THEN " and drains" ELSE " and sleeps")
    /\ UNCHANGED <<sdkVars, accepting, lockHeld, stopRequested, stopping, inflight, processed,
                   wDropped, wFailed, chosen, files, stopLines, teamLeft>>

(* drain(): recorder.swap(spare), one synchronized (lock) block. *)
WSwap(r) ==
    /\ wpc[r] = "swap"
    /\ ~lockHeld[r]
    /\ inflight' = [inflight EXCEPT ![r] = active[r]]
    /\ active' = [active EXCEPT ![r] = <<>>]
    /\ wDropped' = [wDropped EXCEPT ![r] = dropped[r]]
    /\ wpc' = [wpc EXCEPT ![r] = "process"]
    /\ step' = "writer " \o ToString(r) \o " swaps the batch (Recorder.swap)"
    /\ UNCHANGED <<sdkVars, accepting, dropped, lockHeld, accepted, stopRequested, stopping,
                   processed, wFailed, chosen, files, stopLines, teamLeft, padLeft>>

(* drain(): process() each row, out.flush(). Disk work, outside the lock. *)
WProcess(r) ==
    /\ wpc[r] = "process"
    /\ \/ /\ processed' = [processed EXCEPT ![r] = @ \cup Range(inflight[r])]
          /\ inflight' = [inflight EXCEPT ![r] = <<>>]
          /\ wpc' = [wpc EXCEPT ![r] = IF stopping[r] THEN "finish" ELSE "tick"]
          /\ step' = "writer " \o ToString(r) \o " writes the batch to the file"
          /\ UNCHANGED <<recVars, stopRequested, stopping, wDropped, wFailed, chosen, files>>
       \/ Fail(r, "drain")
    /\ UNCHANGED <<sdkVars, stopLines, teamLeft, padLeft>>

(* finish(): summary, #end, close, then the "stop run=" line. *)
WFinish(r) ==
    /\ wpc[r] = "finish"
    /\ \/ /\ stopLines' = [stopLines EXCEPT ![r] = @ + 1]
          /\ wpc' = [wpc EXCEPT ![r] = "done"]
          /\ step' = "writer " \o ToString(r) \o " writes #end, closes the file, logs stop run="
          /\ UNCHANGED <<recVars, stopRequested, stopping, inflight, processed, wDropped, wFailed,
                         chosen, files>>
       \/ /\ Fail(r, "finish")
          /\ UNCHANGED stopLines
    /\ UNCHANGED <<sdkVars, teamLeft, padLeft>>

(* awaitStopRequest() returns, then the failed stop line. *)
WFailedStopLine(r) ==
    /\ wpc[r] = "failwait"
    /\ stopRequested[r]
    /\ stopLines' = [stopLines EXCEPT ![r] = @ + 1]
    /\ wpc' = [wpc EXCEPT ![r] = "done"]
    /\ step' = "writer " \o ToString(r) \o " logs stop run= failed=true"
    /\ UNCHANGED <<sdkVars, recVars, stopRequested, stopping, inflight, processed, wDropped,
                   wFailed, chosen, files, teamLeft, padLeft>>

Writer(r) == WList(r) \/ WCreate(r) \/ WReadStop(r) \/ WSample(r) \/ WSwap(r)
             \/ WProcess(r) \/ WFinish(r) \/ WFailedStopLine(r)
StopSteps(r) == StopRecord(r) \/ StopAccepting(r) \/ StopRequest(r)

(* Every OpMode inited and stopped, every writer finished. *)
Done ==
    /\ sdkRun = N /\ sdkPhase = "stopped"
    /\ \A r \in Runs : wpc[r] \in {"none", "done"}
    /\ UNCHANGED vars

Next ==
    \/ SdkPreInit \/ SessionClose \/ RunBegin \/ SdkPreStart \/ SdkPostStop
    \/ \E r \in Runs : StopSteps(r) \/ TeamRecord(r) \/ Writer(r)
    \/ Done

Fairness ==
    /\ WF_vars(SessionClose)
    /\ \A r \in Runs : WF_vars(StopSteps(r)) /\ WF_vars(Writer(r))

Spec == Init /\ [][Next]_vars /\ Fairness

-----------------------------------------------------------------------------
(* Properties. Each names the harm it guards against in the skill. *)

(* At most one "stop run=" line per OpMode run. *)
OneStopLine == \A r \in Runs : stopLines[r] <= 1

(* A "stop run=" line appears only once the OpMode is over. *)
StopLineOnlyAfterStop == \A r \in Runs : stopLines[r] > 0 => stopIssued[r]

(* A Trace that ends with #end lost no record silently: every record that went *)
(* into a batch reached the writer, and #dropped counts every full-batch drop.  *)
NoSilentLoss ==
    \A r \in Runs :
        (wpc[r] = "done" /\ ~wFailed[r]) =>
            /\ accepted[r] \subseteq processed[r]
            /\ wDropped[r] = dropped[r]

(* Two runs never get the same run number, so never the same Trace file. *)
OwnRunNumber ==
    \A r1, r2 \in Runs :
        (r1 # r2 /\ chosen[r1] # 0 /\ chosen[r2] # 0) => chosen[r1] # chosen[r2]

(* The team's code never waits for the disk: no writer holds the Recorder lock *)
(* while it lists, creates, writes or closes the file.                         *)
LoopNeverWaitsOnDisk ==
    \A r \in Runs : wpc[r] \in {"list", "create", "process", "finish"} => ~lockHeld[r]

(* Every OpMode that stopped gets its "stop run=" line. *)
EveryStoppedRunGetsStopLine == \A r \in Runs : stopIssued[r] ~> stopLines[r] > 0
=============================================================================
