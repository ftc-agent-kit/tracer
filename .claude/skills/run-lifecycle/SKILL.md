---
name: run-lifecycle
description: Model-checks how the Tracer hands one OpMode run between the SDK event-loop thread, the team's OpMode code and the Tracer-writer thread, with TLA+ and TLC. Use when a change touches Session, Run, Recorder's locking, TraceWriter's loop, TraceFiles.next or TracerHook.attach, before trusting that the team's loop never waits on the disk, that no record is lost silently, and that every run gets exactly one stop line in its own Trace file.
---

# Run lifecycle verification

The Tracer runs inside a robot's control loop during a match. A bug in how its three threads share a run can stall the robot or lose the Trace a student needs to debug it. Tests rarely hit these bugs, because each one needs a narrow interleaving of threads. This skill checks every interleaving of a small model of that code with TLC, the TLA+ model checker. For example, moving `writer.requestStop()` above `recorder.stopAccepting()` in `Run.stop` loses the team's last record from a Trace that still ends with `#end`. All 35 Gradle tests pass on that change, and this check fails on it.

## The properties

Each property has a TLA+ name in `formal/run-lifecycle/RunLifecycle.tla`.

| Property | Plain rule | Harm if it breaks |
|---|---|---|
| `LoopNeverWaitsOnDisk` | No writer holds a Recorder's lock while it claims, opens, writes or closes the Trace file. | A slow or failing SD card stalls the team's loop mid-match. |
| `NoSilentLoss` | When a Trace ends with `#end`, every record that went into a batch reached the writer, and `#dropped` counts every record a full batch refused. | The Trace looks complete but is missing commands, often the last ones before stop. |
| `OneStopLine` | Each OpMode run gets at most one `stop run=` logcat line. | An agent that waits for the stop line reads the wrong run's result. |
| `StopLineOnlyAfterStop` | A `stop run=` line appears only after the OpMode is over. | An agent pulls a Trace that is still being written. |
| `EveryStoppedRunGetsStopLine` | Every OpMode that is over gets its stop line in the end. | An agent waits for a line that never comes. |
| `OwnRunNumber` | Two runs never get the same run number, so never the same Trace file. | Two runs write one file. One Trace is lost, and both logcat lines say the same run. |
| `DeviceCopiesBoundDuringRun` | While a `FULL` run's OpMode is between init and stop, the session's device copies record into that run's Recorder. | A motor the team keeps in a static field from auto is missing from teleop's Trace, with no sign why. |
| `BoundOnlyToCurrent` | The device copies record only into `Run.current`. | Commands go to a stopped run's Recorder and vanish, or to a run that never began. |

## Run it

From the repo root:

```sh
formal/run-lifecycle/check.sh             # every check and the drift gate, about 60 s
formal/run-lifecycle/check.sh --mutants   # also proves each check still fails on its broken variant, about 2 min
```

`check.sh` needs Java 11 or newer and the network once. It downloads `tla2tools.jar` v1.7.4 into `formal/run-lifecycle/`, checks its SHA-256, and git ignores it.

Each line of output is one of these:

- `PASS` means the check found no violation within its bounds.
- `KNOWN` means an open finding still reproduces. The check prints the path. Give each open finding an id in `CHECKS` and a line under an `## Open findings` heading here.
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

For each `FAIL`, replay the path against the real code as a Gradle test, one step per numbered line. Use `RunNumberTest` and the two `anUntracedRunEnds...` tests in `FailureTest` as the pattern: they drive the real `Session`, `Run`, `TraceWriter` and `TraceFiles` through the test `Harness`, and `RunNumberTest` holds one writer thread at a chosen point with a `File` subclass instead of a sleep. If the path cannot happen in the Java code, the model is wrong. Fix the model action that allowed the impossible step, and never weaken a property to make it pass. If the path happens in the Java code, it is a bug. Report it with the path, and do not change the property.

## Bounds and assumptions

- Each check runs at most 2 OpMode runs, a batch capacity of 1, at most 2 team records and 1 gamepad record per run. The bounds of each check are in `CHECKS` in `check.sh`. Capacity 1 makes a full batch common, so the drop path is checked.
- A writer may throw at `TraceFiles.next`, at file creation, in `drain` or in `finish`, and `Run.begin` may throw before `writer.start()`. Each check names the failures it allows in `FailAt`.
- The SDK calls the Session hooks in order on one thread. The model also lets the SDK init the next OpMode without `onOpModePostStop`, and `SdkPreInit` then stands for `Session.close()` from either `onOpModePreInit` or `TracerHook.attach`. That path is rare. In the SDK 11.0.0 and 12.0.0 bytecode, `OpModeManagerImpl.runActiveOpMode` calls `callActiveOpModeStop()`, which sends `onOpModePostStop`, before `performOpModeSwap()` and the next `callActiveOpModeInit()`. Restart Robot runs `EventLoopManager.stopEventLoop()` -> `OpModeManagerImpl.stopActiveOpMode()` -> `callActiveOpModeStop()` before `FtcEventLoop` is rebuilt and `TracerHook.attach` runs. The chain from `stopEventLoop()` down is SDK bytecode. The order of stop before rebuild is not in the SDK. It comes from `requestRobotRestart`, which calls `shutdownRobot()` before `requestRobotSetup`, in `FtcRobotController/src/main/java/org/firstinspires/ftc/robotcontroller/internal/FtcRobotControllerActivity.java`. That file is source in the team's project, and a team that edits it can change the order. The stop is missed only when another listener's `onOpModePostStop` throws, because `callActiveOpModeStop` has no try/catch per listener. The event loop then ends, so no next init follows. The stop line comes at Restart Robot through `TracerHook.attach`, or never if the app dies.
- `TraceFiles.HIGHEST_CLAIMED` is static, so `highClaimed` outlives Restart Robot. A restart of the app clears it; then `next` trusts the files on disk and `createNewFile` skips a number whose file exists.
- The team's code may record at any time after its run began, also after stop.
- The writer's 20 ms sleep and its drain on every fifth tick are a free choice between drain and sleep.
- Nothing interrupts the `Tracer-writer` thread. The `InterruptedException` branch is not modeled.
- The model treats each `synchronized (lock)` block and each volatile write as atomic. It assumes the Java memory model's guarantees for them.
- "Reached the writer" means `process()` saw the record, so it counts in `#summary`. The change-only filter, the 64 MiB truncation and the text of each line are not modeled.

## Not covered

- Whether any Tracer call can throw into the team's code. `TracingTelemetry`, and the lookups and device calls of `TracingHardwareMap`, `TracedMotor`, `TracedServo` and `TracedCRServo`, are outside the model. Only the map's `bind` and `unbind` are in it.
- The reset of the device copies before each init. `StaticHolderTest` covers it against the SDK's own reset.
- A team thread from an old OpMode that still uses a device copy after the next run began. It records into the new run, as `Tracer.log` does.
- Other locks on the team's thread, such as `HardwareMap.lock` in `TracingHardwareMap`.
- Which old Traces `TraceFiles.next` deletes. The model lets any Trace file vanish at any time when `Deletes = TRUE`, which covers deletion by hand and by `next`. It does not model the `LIVE` set that keeps `next` away from a Trace still being written; `TraceLimitsTest.neverDeletesATraceWhoseWriterIsStillGoing` covers that.
- An app restart, which clears `TraceFiles.HIGHEST_CLAIMED`.
- `LineOut`, `NameTable`, `LoopClock` and the Trace format.
- `Tracer.log` from an old OpMode's thread after the next run began. It records into `Run.current`, which is the new run.

## Fixed findings

No finding is open. The two below were found by this model and fixed. Each check now passes, and a mutant that restores the old code must fail it.

- **F1, run number shared by two runs.** Checks `own-run-number` and `own-run-number-deletes`. `TraceFiles.next` picked one more than the highest run number on disk, but `TraceWriter.open` created the file later, and `Run.stop` returns at once. So the next run's writer could list the folder before the last one had created its file, and both used run 1 and one file. Now `next` claims the number and creates the empty file with `createNewFile` in one `synchronized (CLAIMS)` block shared by every `TraceFiles`, and it never goes below `HIGHEST_CLAIMED`. `RunNumberTest` replays the path with two OpModes of different names, so the exclusive create alone cannot save a run number when the lock is gone. Mutant `old-next` restores the old `next` and fails `own-run-number`. Mutant `no-claims-lock` keeps the exclusive create but drops the lock, and fails `own-run-number`. Mutant `no-high-water` drops `HIGHEST_CLAIMED` and fails `own-run-number-deletes`, where run 1's file is deleted before writer 2 lists the folder.
- **F2, no stop line for an untraced run cut short.** Check `stop-line-comes-untraced`. When `Run.begin` threw, `Session` kept the OpMode in `untraced`, but `onOpModePreInit` set `untraced = null` and Restart Robot replaced the Session, so the run never got its stop line. Now `Session.close()` calls `endUntraced()`, which logs the failed stop line once and clears `untraced`. `onOpModePreInit` and `TracerHook.attach` both call `close()`. The two `anUntracedRunEnds...` tests in `FailureTest` replay both paths. Mutant `untraced-dropped-at-init` restores the silent clear and fails the check.

## Coverage record

Sync commit: `dd7d25a` (2026-12-09). The model was last confirmed against this commit. `check.sh` reads this line and the file paths in the table below.

| File | Functions and lines covered | Model actions | Checks |
|---|---|---|---|
| `src/main/java/org/ftcagentkit/tracer/Session.java` | `onOpModePreInit` (`close()`, resets the device copies, skips OpModes that are not the team's, reads `TracerMode`, sets `untraced` for OFF, `Run.begin` with the session's map in FULL, catch sets `untraced`), `onOpModePreStart`, `onOpModePostStop` (`run.stop()` or `endUntraced()`), `close` (`endUntraced()`, then stops a run left open), `endUntraced` | `SdkPreInit`, `SessionClose`, `RunBegin`, `SdkPreStart`, `SdkPostStop` | all |
| `src/main/java/org/ftcagentkit/tracer/Run.java` | `begin` (binds the map, records init, `writer.start()`, then `current = run`; the catch unbinds), `start`, `stop` (in order: text(STOP), `stopAccepting`, `unbind`, `current = null`, `requestStop`) | `RunBegin`, `SdkPreStart`, `StopRecord`, `StopAccepting`, `StopRequest` | all |
| `src/main/java/org/ftcagentkit/tracer/TracingHardwareMap.java` | `bind`, `unbind` (only if still bound to that Recorder), and the volatile `rec` its failed lookups record into | `RunBegin`, `StopAccepting` | device-binding |
| `src/main/java/org/ftcagentkit/tracer/DeviceNames.java` | `bind`, `unbind`, and the one volatile read of `bound` per record | `RunBegin`, `StopAccepting` | device-binding |
| `src/main/java/org/ftcagentkit/tracer/Recorder.java` | every `synchronized (lock)` block, `appendLocked` (accepting check, capacity, `dropped++`), `swap`, `stopAccepting` | `Record`, `TeamRecord`, `WSample`, `WSwap`, `StopAccepting` | loss-one-run, loss-two-runs |
| `src/main/java/org/ftcagentkit/tracer/TraceWriter.java` | `run` (read `stopRequested`, sample, drain on stop or fifth tick, break, `finish`), its catch block (`stopAccepting`, `awaitStopRequest`, failed stop line), `open` (sets `opened` to the claim, then opens the claimed file), the `finally` that calls `TraceFiles.release` on `opened`, `drain`, `sync` (on the writer thread, after a drain, outside the lock), `finish` (`#end`, `sync`, close, stop line), `requestStop`, `awaitStopRequest` | `WClaim`, `WOpen`, `WReadStop`, `WSample`, `WSwap`, `WProcess`, `WFinish`, `Fail`, `WFailedStopLine` | all |
| `src/main/java/org/ftcagentkit/tracer/TraceFiles.java` | `next` (one `synchronized (CLAIMS)` block: lists the folder, picks one more than the highest of the files and `HIGHEST_CLAIMED`, deletes old Traces not in `LIVE`, `createNewFile` with retry), `release` | `WClaim`, `DeleteTrace` | own-run-number, own-run-number-deletes |
| `src/main/java/org/ftcagentkit/tracer/TracerHook.java` | `attach` (unregisters and closes the old Session, registers a new one) | `SdkPreInit` when the SDK moves on without `onOpModePostStop` (its `endUntraced()`), `SessionClose` | stop-line-comes-traced, stop-line-comes-untraced |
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
| `old-next` | `TraceFiles.next` picks the number from the listing alone, and `TraceWriter.open` creates the file later, as before the F1 fix | own-run-number (`OwnRunNumber`) |
| `no-claims-lock` | `TraceFiles.next` drops `synchronized (CLAIMS)` and keeps `createNewFile`, so another writer can list the folder between this one picking the number and creating its file | own-run-number (`OwnRunNumber`) |
| `no-high-water` | `TraceFiles.next` drops `HIGHEST_CLAIMED` and trusts only the files on disk | own-run-number-deletes (`OwnRunNumber`) |
| `untraced-dropped-at-init` | `onOpModePreInit` sets `untraced = null` without the failed stop line, as before the F2 fix | stop-line-comes-untraced (`EveryStoppedRunGetsStopLine`) |
| `no-unbind-at-stop` | `Run.stop` no longer calls `hardwareMap.unbind(recorder)` | device-binding (`BoundOnlyToCurrent`) |
| `no-unbind-on-throw` | `Run.begin` binds the map, then throws, and its catch no longer unbinds | device-binding (`BoundOnlyToCurrent`) |
| `no-bind` | `Run.begin` hands the OpMode the session's map without binding it | device-binding (`DeviceCopiesBoundDuringRun`) |
