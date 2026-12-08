---
name: run-lifecycle
description: Model-checks how the Tracer hands one OpMode run between the SDK event-loop thread, the team's OpMode code and the Tracer-writer thread, with TLA+ and TLC. Use when a change touches Session, Run, Recorder's locking, TraceWriter's loop, TraceFiles.next or TracerHook.attach, before trusting that the team's loop never waits on the disk, that no record is lost silently, and that every run gets exactly one stop line in its own Trace file.
---

# Run lifecycle verification

The Tracer runs inside a robot's control loop during a match. A bug in how its three threads share a run can stall the robot or lose the Trace a student needs to debug it. Tests rarely hit these bugs, because each one needs a narrow interleaving of threads. This skill checks every interleaving of a small model of that code with TLC, the TLA+ model checker. For example, moving `writer.requestStop()` above `recorder.stopAccepting()` in `Run.stop` loses the team's last record from a Trace that still ends with `#end`. All 29 Gradle tests pass on that change, and this check fails on it.

## The properties

Each property has a TLA+ name in `formal/run-lifecycle/RunLifecycle.tla`.

| Property | Plain rule | Harm if it breaks |
|---|---|---|
| `LoopNeverWaitsOnDisk` | No writer holds a Recorder's lock while it lists, creates, writes or closes the Trace file. | A slow or failing SD card stalls the team's loop mid-match. |
| `NoSilentLoss` | When a Trace ends with `#end`, every record that went into a batch reached the writer, and `#dropped` counts every record a full batch refused. | The Trace looks complete but is missing commands, often the last ones before stop. |
| `OneStopLine` | Each OpMode run gets at most one `stop run=` logcat line. | An agent that waits for the stop line reads the wrong run's result. |
| `StopLineOnlyAfterStop` | A `stop run=` line appears only after the OpMode is over. | An agent pulls a Trace that is still being written. |
| `EveryStoppedRunGetsStopLine` | Every OpMode that is over gets its stop line in the end. | An agent waits for a line that never comes. |
| `OwnRunNumber` | Two runs never get the same run number, so never the same Trace file. | Two runs write one file. One Trace is lost, and both logcat lines say the same run. |

## Run it

From the repo root:

```sh
formal/run-lifecycle/check.sh             # every check and the drift gate, about 30 s
formal/run-lifecycle/check.sh --mutants   # also proves each check still fails on its broken variant, about 35 s
formal/run-lifecycle/replay.sh            # replays the open findings against the real Java classes
```

`check.sh` needs Java 11 or newer and the network once. It downloads `tla2tools.jar` v1.7.4 into `formal/run-lifecycle/`, checks its SHA-256, and git ignores it. `replay.sh` needs `build/aar-classes/`, which `./gradlew --offline --no-daemon extractFtcSdk` makes.

Each line of output is one of these:

- `PASS` means the check found no violation within its bounds.
- `KNOWN` means an open finding from the list below still reproduces. The check prints the path.
- `FAIL` means a new violation. The check prints the counterexample as numbered steps in the code's words.
- `FIXED?` means a known finding no longer reproduces. Confirm the fix in the Java code, then set that check's expectation to `pass` in `CHECKS` in `check.sh` and close the finding here.
- `ERROR` means TLC did not finish, usually a syntax error after a model edit.
- `DRIFT` means a covered file changed since the sync commit. The model may no longer describe the code, so a `PASS` proves nothing until you re-read the changed code against the model.

Exit codes: 0 means every check came out as expected. 1 means a `FAIL`, `ERROR`, `FIXED?` or uncaught mutant. 2 means the checks came out as expected but `DRIFT` was reported.

Read every result with the pstack `/statechart` skill as well. It shows each violation as its shortest path in plain words and draws the passing model as a chart. Give it `formal/run-lifecycle/RunLifecycle.tla` and the constants and property lines of one check from `CHECKS` in `check.sh`.

## When a change touches covered code

1. Find the changed files in the coverage table below. The drift gate in `check.sh` prints the rows for you.
2. Open each model action the row names and compare it with the Java code line by line. One action is one step that no other thread can split: one `synchronized (lock)` block, one volatile write, or one stretch of writer-thread work between them. Keep that rule when you edit.
3. If the change was meant to alter behavior, edit the actions so they mirror the new code. Add a check to `CHECKS` if the change adds a new promise. Add a mutant to `mutate()` and `MUTANTS` that breaks that promise.
4. Run `check.sh --mutants`. Every mutant must be caught.
5. Commit, then move the sync commit below to the new commit. Move it only after you confirm that the model describes the code at that commit.

## A real bug or a modeling error

For each `FAIL`, replay the path against the real code, one step per numbered line. Use `formal/run-lifecycle/replay/Replay.java` as the pattern: it drives the real `Session`, `Run`, `TraceWriter` and `TraceFiles` through the test `Harness` and holds one thread at a chosen point. If the path cannot happen in the Java code, the model is wrong. Fix the model action that allowed the impossible step, and never weaken a property to make it pass. If the path happens in the Java code, it is a bug. Report it with the path, and do not change the property.

## Bounds and assumptions

- Each check runs at most 2 OpMode runs, a batch capacity of 1, at most 2 team records and 1 gamepad record per run. The bounds of each check are in `CHECKS` in `check.sh`. Capacity 1 makes a full batch common, so the drop path is checked.
- A writer may throw at `TraceFiles.next`, at file creation, in `drain` or in `finish`, and `Run.begin` may throw before `writer.start()`. Each check names the failures it allows in `FailAt`.
- The SDK calls the Session hooks in order on one thread. The model also lets the SDK init the next OpMode without `onOpModePostStop`. That stands for Restart Robot, where `TracerHook.attach` closes the old Session, and for any other missed stop.
- The team's code may record at any time after its run began, also after stop.
- The writer's 20 ms sleep and its drain on every fifth tick are a free choice between drain and sleep.
- Nothing interrupts the `Tracer-writer` thread. The `InterruptedException` branch is not modeled.
- The model treats each `synchronized (lock)` block and each volatile write as atomic. It assumes the Java memory model's guarantees for them.
- "Reached the writer" means `process()` saw the record, so it counts in `#summary`. The change-only filter, the 64 MiB truncation and the text of each line are not modeled.

## Not covered

- Whether any Tracer call can throw into the team's code. `TracingTelemetry`, `TracingHardwareMap`, `TracedMotor`, `TracedServo` and `TracedCRServo` are outside the model.
- Other locks on the team's thread, such as `HardwareMap.lock` in `TracingHardwareMap`.
- `TraceFiles.next` deleting old Traces, `LineOut`, `NameTable`, `LoopClock` and the Trace format.
- `Tracer.log` from an old OpMode's thread after the next run began. It records into `Run.current`, which is the new run.

## Open findings

- **F1, run number shared by two runs.** Check `own-run-number`. `TraceFiles.next` picks one more than the highest run number on disk, but the file appears only later, when `TraceWriter.open` creates it on the writer thread. `Run.stop` returns at once, so the next run's writer can list the folder before the last run's writer has created its file. Path: the SDK inits OpMode 1 and writer 1 starts. The SDK stops OpMode 1 and inits OpMode 2. Writer 1 lists the folder and picks run 1. Writer 2 lists the folder and also picks run 1. With the same OpMode name in the same second, both writers open the same file. `replay.sh` reproduces it on the real classes: both runs log `init run=1` and `stop run=1`, and the one file mixes both runs. It needs the next init before the last writer has created its file, so a slow card makes it more likely. Mutant `next-and-create-atomic` shows that the property holds when picking the number and creating the file are one step for all writers.
- **F2, no stop line for an untraced run cut short.** Check `stop-line-comes-untraced`. When `Run.begin` throws, `Session` keeps the OpMode in `untraced` and logs the failed stop line at `onOpModePostStop`. If the SDK inits the next OpMode first, or Restart Robot replaces the Session, `untraced` is dropped and that run never gets a stop line. `replay.sh` reproduces the Restart Robot path. Whether the SDK sends `onOpModePostStop` to the old Session before it reattaches has not been checked against the SDK.

## Coverage record

Sync commit: `636491d` (2026-12-07). The model was last confirmed against this commit. `check.sh` reads this line and the file paths in the table below.

| File | Functions and lines covered | Model actions | Checks |
|---|---|---|---|
| `src/main/java/org/ftcagentkit/tracer/Session.java` | `onOpModePreInit` (clears `untraced`, `close()`, `Run.begin`, catch sets `untraced`), `onOpModePreStart`, `onOpModePostStop` (`run.stop()` or the failed stop line), `close` | `SdkPreInit`, `SessionClose`, `RunBegin`, `SdkPreStart`, `SdkPostStop` | all |
| `src/main/java/org/ftcagentkit/tracer/Run.java` | `begin` (records init, `writer.start()`, then `current = run`), `start`, `stop` (in order: text(STOP), `stopAccepting`, `current = null`, `requestStop`) | `RunBegin`, `SdkPreStart`, `StopRecord`, `StopAccepting`, `StopRequest` | all |
| `src/main/java/org/ftcagentkit/tracer/Recorder.java` | every `synchronized (lock)` block, `appendLocked` (accepting check, capacity, `dropped++`), `swap`, `stopAccepting` | `Record`, `TeamRecord`, `WSample`, `WSwap`, `StopAccepting` | loss-one-run, loss-two-runs |
| `src/main/java/org/ftcagentkit/tracer/TraceWriter.java` | `run` (read `stopRequested`, sample, drain on stop or fifth tick, break, `finish`), its catch block (`stopAccepting`, `awaitStopRequest`, failed stop line), `open`, `drain`, `finish`, `requestStop`, `awaitStopRequest` | `WList`, `WCreate`, `WReadStop`, `WSample`, `WSwap`, `WProcess`, `WFinish`, `Fail`, `WFailedStopLine` | all |
| `src/main/java/org/ftcagentkit/tracer/TraceFiles.java` | `next` (lists the folder, picks the highest run plus one; the caller creates the file) | `WList`, `WCreate` | own-run-number |
| `src/main/java/org/ftcagentkit/tracer/TracerHook.java` | `attach` (unregisters and closes the old Session, registers a new one) | `SdkPreInit` when the SDK moves on without `onOpModePostStop`, `SessionClose` | stop-line-comes-traced, stop-line-comes-untraced |
| `src/main/java/org/ftcagentkit/tracer/GamepadSampler.java` | `sample` records on the writer thread | `WSample` | loss-one-run |
| `src/main/java/org/ftcagentkit/tracer/Tracer.java` | `log` and `loopStart` record through `Run.current` | `TeamRecord` | loss-one-run, loss-two-runs |

The mutants in `check.sh` and the Java change each one mirrors:

| Mutant | Java change it mirrors | Check that catches it |
|---|---|---|
| `stop-before-stop-accepting` | `Run.stop` calls `writer.requestStop()` before `recorder.stopAccepting()` | loss-one-run (`NoSilentLoss`) |
| `break-before-drain` | `TraceWriter.run` moves `if (stopping) break;` above the final drain | loss-one-run (`NoSilentLoss`) |
| `stop-line-before-close` | `TraceWriter.finish` logs the stop line before `out.close()`, and close throws | stop-lines (`OneStopLine`) |
| `no-await-stop` | the catch block of `TraceWriter.run` no longer calls `awaitStopRequest()` | stop-lines (`StopLineOnlyAfterStop`) |
| `lock-over-disk` | `TraceWriter.drain` processes the batch inside Recorder's `synchronized (lock)` | loss-one-run (`LoopNeverWaitsOnDisk`) |
| `no-request-stop` | `Run.stop` no longer calls `writer.requestStop()` | stop-line-comes-traced (`EveryStoppedRunGetsStopLine`) |
| `next-and-create-atomic` | a fix for F1, not a break: one lock around `TraceFiles.next` and file creation | own-run-number must pass |
