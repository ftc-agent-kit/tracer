#!/usr/bin/env bash
# Model-checks RunLifecycle.tla with TLC. Run from anywhere:
#   formal/run-lifecycle/check.sh            every check, plus the drift gate
#   formal/run-lifecycle/check.sh --mutants  also proves each check fails on its broken variant
# Exit: 0 all checks as expected; 1 a check failed, errored, or a mutant was not caught;
#       2 checks as expected, but covered code changed since the sync commit.
set -u

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/../.." && pwd)"
SKILL="$REPO/.claude/skills/run-lifecycle/SKILL.md"
MODEL="$HERE/RunLifecycle.tla"

TLA_VERSION="v1.7.4"
TLA_SHA256="936a262061c914694dfd669a543be24573c45d5aa0ff20a8b96b23d01e050e88"
JAR="$HERE/tla2tools.jar"

ALL='{"Run.begin", "TraceFiles.next", "open", "drain", "finish"}'
WRITER='{"TraceFiles.next", "open", "drain", "finish"}'
BEGIN='{"Run.begin"}'

# name | constants | properties | expected ("pass" or a known finding id)
CHECKS="
loss-one-run|N = 1 Cap = 1 TeamRecs = 2 Pads = 1 FailAt = {} Deletes = FALSE|INVARIANT NoSilentLoss INVARIANT LoopNeverWaitsOnDisk|pass
loss-two-runs|N = 2 Cap = 1 TeamRecs = 1 Pads = 0 FailAt = {} Deletes = FALSE|INVARIANT NoSilentLoss INVARIANT LoopNeverWaitsOnDisk|pass
stop-lines|N = 2 Cap = 1 TeamRecs = 0 Pads = 0 FailAt = $ALL Deletes = FALSE|INVARIANT OneStopLine INVARIANT StopLineOnlyAfterStop|pass
stop-line-comes-traced|N = 2 Cap = 1 TeamRecs = 0 Pads = 0 FailAt = $WRITER Deletes = FALSE|PROPERTY EveryStoppedRunGetsStopLine|pass
stop-line-comes-untraced|N = 2 Cap = 1 TeamRecs = 0 Pads = 0 FailAt = $ALL Deletes = FALSE|PROPERTY EveryStoppedRunGetsStopLine|pass
own-run-number|N = 2 Cap = 1 TeamRecs = 0 Pads = 0 FailAt = {} Deletes = FALSE|INVARIANT OwnRunNumber|pass
own-run-number-deletes|N = 2 Cap = 1 TeamRecs = 0 Pads = 0 FailAt = {} Deletes = TRUE|INVARIANT OwnRunNumber|pass
device-binding|N = 2 Cap = 1 TeamRecs = 0 Pads = 0 FailAt = $BEGIN Deletes = FALSE|INVARIANT DeviceCopiesBoundDuringRun INVARIANT BoundOnlyToCurrent|pass
"

WORK="$(mktemp -d "${TMPDIR:-/tmp}/run-lifecycle.XXXXXX")"
trap '[ -n "${KEEP:-}" ] || rm -rf "$WORK"' EXIT

fetch_tla() {
  if [ ! -f "$JAR" ]; then
    echo "Fetching tla2tools.jar $TLA_VERSION"
    curl -fsSL -o "$JAR.part" "https://github.com/tlaplus/tlaplus/releases/download/$TLA_VERSION/tla2tools.jar" || {
      echo "ERROR: could not download tla2tools.jar"; rm -f "$JAR.part"; exit 1; }
    mv "$JAR.part" "$JAR"
  fi
  local got
  got="$(shasum -a 256 "$JAR" | cut -d' ' -f1)"
  if [ "$got" != "$TLA_SHA256" ]; then
    echo "ERROR: tla2tools.jar has SHA-256 $got, expected $TLA_SHA256. Delete it and rerun."
    exit 1
  fi
}

# Prints the counterexample as numbered steps from the model's step labels.
print_path() {
  grep -E '^/\\ step = |Back to state|Stuttering' "$1" \
    | sed -e 's/^\/\\ step = "\(.*\)"$/\1/' -e 's/^State [0-9]*: //' -e 's/^<*Stuttering>*$/(nothing else happens from here on)/' \
    | grep -v '^start$' | awk '{ printf "      %d. %s\n", NR, $0 }'
  if grep -q "Temporal properties were violated" "$1" && ! grep -qE "Back to state|Stuttering" "$1"; then
    echo "      (no step can follow: the threads wait here forever)"
  fi
}

# run_tlc <model file> <name> <constants> <properties>; sets RESULT to PASS, FAIL or ERROR.
run_tlc() {
  local model="$1" name="$2" consts="$3" props="$4"
  local dir="$WORK/$name.$$.$RANDOM"
  mkdir -p "$dir"
  cp "$model" "$dir/RunLifecycle.tla"
  {
    echo "CONSTANTS $consts"
    echo "SPECIFICATION Spec"
    echo "VIEW View"
    echo "$props" | perl -pe 's/ (INVARIANT|PROPERTY) /\n$1 /g'
  } > "$dir/check.cfg"
  (cd "$dir" && java -Xmx2g -XX:+UseParallelGC -Dtlc2.tool.queue.IStateQueue=StateDeque \
     -cp "$JAR" tlc2.TLC -workers auto -metadir "$dir/states" -config check.cfg RunLifecycle.tla \
     > "$dir/tlc.out" 2>&1)
  OUT="$dir/tlc.out"
  if grep -q "Model checking completed. No error has been found." "$OUT"; then
    RESULT=PASS
  elif grep -qE "is violated|Temporal properties were violated|Deadlock reached" "$OUT"; then
    RESULT=FAIL
  else
    RESULT=ERROR
  fi
  STATES="$(grep -oE '[0-9,]+ distinct states found' "$OUT" | tail -1)"
  rm -rf "$dir/states"
}

drift_gate() {
  local sync files changed
  sync="$(sed -n 's/^Sync commit: `\([0-9a-f]*\)`.*/\1/p' "$SKILL" | head -1)"
  files="$(sed -n 's/^| `\(src\/main\/[^`]*\)`.*/\1/p' "$SKILL" | sort -u)"
  if [ -z "$sync" ] || [ -z "$files" ]; then
    echo "DRIFT GATE: could not read the sync commit or the coverage table from $SKILL"
    return 1
  fi
  # shellcheck disable=SC2086
  changed="$(cd "$REPO" && git diff --name-only "$sync" -- $files 2>&1)" || {
    echo "DRIFT GATE: git diff against sync commit $sync failed: $changed"; return 1; }
  if [ -z "$changed" ]; then
    echo "Drift gate: covered code matches sync commit $sync."
    return 0
  fi
  echo "DRIFT: covered code changed since sync commit $sync. Re-read these files and the model"
  echo "actions the coverage table maps them to, before trusting the results above:"
  for f in $changed; do
    grep -F "| \`$f\`" "$SKILL" | sed 's/^/  /'
  done
  return 2
}

# Each mutant mirrors one change to the Java code that breaks a property.
# mutate <name> <file>: applies the mutant to file.
mutate() {
  case "$1" in
    stop-before-stop-accepting)  # Run.stop: writer.requestStop() moved above recorder.stopAccepting()
      # Order becomes rec, req, acc, done. Run.stop now returns after stopAccepting, so sdkPhase moves there.
      perl -0pi -e 's/(\/\\ Record\(r, "stop"\)\n    \/\\ stopPc\x27 = \[stopPc EXCEPT !\[r\] = )"acc"/$1"req"/;
        s/(\/\\ current\x27 = IF current = r THEN 0 ELSE current\n    \/\\ stopPc\x27 = \[stopPc EXCEPT !\[r\] = )"req"\]\n/$1"done"]\n    \/\\ sdkPhase\x27 = IF sdkPhase = "poststop" THEN "stopped" ELSE sdkPhase\n/;
        s/UNCHANGED <<sdkRun, sdkPhase, sessionRun, untraced, fullRuns, stopIssued,\n                   active, dropped/UNCHANGED <<sdkRun, sessionRun, untraced, fullRuns, stopIssued,\n                   active, dropped/;
        s/(\/\\ stopRequested\x27 = \[stopRequested EXCEPT !\[r\] = TRUE\]\n    \/\\ stopPc\x27 = \[stopPc EXCEPT !\[r\] = )"done"\]\n    \/\\ sdkPhase\x27 = IF sdkPhase = "poststop" THEN "stopped" ELSE sdkPhase\n/$1"acc"]\n/;
        s/UNCHANGED <<sdkRun, sessionRun, untraced, current, bound, fullRuns, stopIssued, recVars,/UNCHANGED <<sdkRun, sdkPhase, sessionRun, untraced, current, bound, fullRuns, stopIssued, recVars,/' "$2" ;;
    break-before-drain)  # TraceWriter.run: "if (stopping) break;" moved up, right after reading stopRequested
      perl -0pi -e 's/\/\\ wpc\x27 = \[wpc EXCEPT !\[r\] = "sample"\]/\/\\ wpc\x27 = [wpc EXCEPT ![r] = IF stopRequested[r] THEN "finish" ELSE "sample"]/;
                    s/IF stopping\[r\] THEN \{"swap"\} ELSE \{"swap", "tick"\}/{"swap", "tick"}/;
                    s/IF stopping\[r\] THEN "finish" ELSE "tick"/"tick"/' "$2" ;;
    stop-line-before-close)  # TraceWriter.finish: stop line logged before out.close(), and close throws
      perl -0pi -e 's/\/\\ Fail\(r, "finish"\)\n          \/\\ UNCHANGED stopLines/\/\\ Fail(r, "finish")\n          \/\\ stopLines\x27 = [stopLines EXCEPT ![r] = \@ + 1]/' "$2" ;;
    no-await-stop)  # TraceWriter.run catch block: awaitStopRequest() removed
      perl -0pi -e 's/\/\\ wpc\[r\] = "failwait"\n    \/\\ stopRequested\[r\]/\/\\ wpc[r] = "failwait"/' "$2" ;;
    lock-over-disk)  # TraceWriter.drain: process() moved inside Recorder's synchronized (lock)
      perl -0pi -e 's/(\/\\ wpc\x27 = \[wpc EXCEPT !\[r\] = "process"\])/$1\n    \/\\ lockHeld\x27 = [lockHeld EXCEPT ![r] = TRUE]/;
                    s/UNCHANGED <<sdkVars, accepting, dropped, lockHeld, accepted, stopRequested, stopping,/UNCHANGED <<sdkVars, accepting, dropped, accepted, stopRequested, stopping,/' "$2" ;;
    no-request-stop)  # Run.stop: writer.requestStop() removed
      perl -0pi -e 's/stopRequested\x27 = \[stopRequested EXCEPT !\[r\] = TRUE\]/stopRequested\x27 = stopRequested/' "$2" ;;
    old-next)  # TraceFiles.next as before the F1 fix: names the file from the listing only, open() creates it later
      perl -0pi -e 's/NextRun == Max\(files \\cup \{highClaimed\}\) \+ 1/NextRun == Max(files \\cup {0}) + 1/;
                    s/\/\\ files\x27 = files \\cup \{NextRun\}/\/\\ files\x27 = files/;
                    s/wFailed, chosen,\n                         files, highClaimed>>/wFailed, chosen,\n                         highClaimed>>\n          \/\\ files\x27 = files \\cup {chosen[r]}/;
                    s/claims run "\n( +)\\o ToString\(NextRun\) \\o " and creates its file"/lists the folder and picks run "\n$1\\o ToString(NextRun)/;
                    s/opens the Trace file of run/creates the Trace file of run/' "$2" ;;
    no-claims-lock)  # TraceFiles.next without synchronized (CLAIMS): lists and picks, then createNewFile later.
      # The model has run numbers, not names, so the create always succeeds, as for two OpModes of different names.
      SPLIT='WClaim(r) ==
    \/ /\ wpc[r] = "list"
       /\ chosen\x27 = [chosen EXCEPT ![r] = NextRun]
       /\ wpc\x27 = [wpc EXCEPT ![r] = "create"]
       /\ step\x27 = "writer " \o ToString(r) \o " (TraceFiles.next) lists the folder and picks run " \o ToString(NextRun)
       /\ UNCHANGED <<sdkVars, recVars, stopRequested, stopping, inflight, processed, wDropped, wFailed,
                      files, highClaimed, stopLines, teamLeft, padLeft>>
    \/ /\ wpc[r] = "create"
       /\ files\x27 = files \cup {chosen[r]}
       /\ highClaimed\x27 = chosen[r]
       /\ wpc\x27 = [wpc EXCEPT ![r] = "open"]
       /\ step\x27 = "writer " \o ToString(r) \o " (TraceFiles.next) creates the file of run " \o ToString(chosen[r])
       /\ UNCHANGED <<sdkVars, recVars, stopRequested, stopping, inflight, processed, wDropped, wFailed,
                      chosen, stopLines, teamLeft, padLeft>>
    \/ /\ wpc[r] = "list"
       /\ Fail(r, "TraceFiles.next")
       /\ UNCHANGED <<sdkVars, stopLines, teamLeft, padLeft>>
' perl -0pi -e '$s = $ENV{SPLIT}; $s =~ s/\\x27/\x27/g; s/WClaim\(r\) ==\n.*?\n\n/$s\n/s' "$2" ;;
    no-high-water)  # TraceFiles.next forgets HIGHEST_CLAIMED and trusts only the files on disk
      perl -0pi -e 's/NextRun == Max\(files \\cup \{highClaimed\}\) \+ 1/NextRun == Max(files \\cup {0}) + 1/' "$2" ;;
    untraced-dropped-at-init)  # Session.onOpModePreInit and close() clear untraced without its stop line, as before the F2 fix
      perl -0pi -e 's/stopLines\x27 = IF untraced # 0 THEN \[stopLines EXCEPT !\[untraced\] = \@ \+ 1\] ELSE stopLines/stopLines\x27 = stopLines/;
                    s/; close\(\) logs the failed stop line of untraced OpMode /; untraced = null drops untraced OpMode /' "$2" ;;
    no-unbind-at-stop)  # Run.stop no longer calls hardwareMap.unbind(recorder)
      perl -0pi -e 's/\/\\ bound\x27 = IF bound = r THEN 0 ELSE bound\n//;
                    s/(UNCHANGED <<sdkRun, sdkPhase, sessionRun, untraced, )fullRuns, stopIssued,/$1bound, fullRuns, stopIssued,/' "$2" ;;
    no-unbind-on-throw)  # Run.begin binds the map, then throws, and its catch no longer unbinds
      perl -0pi -e 's/UNCHANGED <<current, bound, fullRuns, recVars, wpc>>/UNCHANGED <<current, fullRuns, recVars, wpc>>\n          \/\\ bound\x27 = r/' "$2" ;;
    no-bind)  # Run.begin hands the OpMode the session's map without binding it, as copies made per run would need
      perl -0pi -e 's/bound\x27 = IF full THEN r ELSE bound/bound\x27 = bound/' "$2" ;;
  esac
}

# mutant | check it must flip | what the check must now report
MUTANTS="
stop-before-stop-accepting|loss-one-run|FAIL
break-before-drain|loss-one-run|FAIL
stop-line-before-close|stop-lines|FAIL
no-await-stop|stop-lines|FAIL
lock-over-disk|loss-one-run|FAIL
no-request-stop|stop-line-comes-traced|FAIL
old-next|own-run-number|FAIL
no-claims-lock|own-run-number|FAIL
no-high-water|own-run-number-deletes|FAIL
untraced-dropped-at-init|stop-line-comes-untraced|FAIL
no-unbind-at-stop|device-binding|FAIL
no-unbind-on-throw|device-binding|FAIL
no-bind|device-binding|FAIL
"

check_line() { echo "$CHECKS" | grep "^$1|"; }

command -v java >/dev/null || { echo "ERROR: java not found (JDK 11 or newer)"; exit 1; }
fetch_tla

STATUS=0
start=$(date +%s)
echo "Model: $MODEL"
while IFS='|' read -r name consts props expect; do
  [ -z "$name" ] && continue
  run_tlc "$MODEL" "$name" "$consts" "$props"
  if [ "$RESULT" = PASS ] && [ "$expect" = pass ]; then
    echo "PASS   $name ($STATES; $props)"
  elif [ "$RESULT" = FAIL ] && [ "$expect" != pass ]; then
    echo "KNOWN  $name: open finding $expect still reproduces ($props). Path:"
    print_path "$OUT"
  elif [ "$RESULT" = PASS ]; then
    echo "FIXED? $name: known finding $expect no longer reproduces. Confirm the fix in the Java code,"
    echo "       then mark the check 'pass' here and close $expect in the skill."
    STATUS=1
  elif [ "$RESULT" = FAIL ]; then
    echo "FAIL   $name ($props). Counterexample:"
    print_path "$OUT"
    grep -E "is violated|Temporal properties were violated|Deadlock reached" "$OUT" | head -1 | sed 's/^/      /'
    STATUS=1
  else
    echo "ERROR  $name: TLC did not finish. Last lines:"
    tail -15 "$OUT" | sed 's/^/      /'
    STATUS=1
  fi
done <<< "$CHECKS"

if [ "${1:-}" = "--mutants" ]; then
  while IFS='|' read -r mutant target want; do
    [ -z "$mutant" ] && continue
    cp "$MODEL" "$WORK/mutant.tla"
    mutate "$mutant" "$WORK/mutant.tla"
    if cmp -s "$MODEL" "$WORK/mutant.tla"; then
      echo "MUTANT $mutant: the substitution no longer matches the model. Update mutate() in check.sh."
      STATUS=1; continue
    fi
    IFS='|' read -r _ consts props _ <<< "$(check_line "$target")"
    run_tlc "$WORK/mutant.tla" "$mutant" "$consts" "$props"
    if [ "$RESULT" = "$want" ]; then
      echo "MUTANT $mutant: $target reports $RESULT, as it must."
      [ "$RESULT" = FAIL ] && print_path "$OUT"
    else
      echo "MUTANT $mutant: $target reports $RESULT, expected $want. The check cannot see this break."
      STATUS=1
    fi
  done <<< "$MUTANTS"
fi

drift_gate
drift=$?
echo "Took $(( $(date +%s) - start )) s."
if [ "$STATUS" -ne 0 ]; then exit 1; fi
if [ "$drift" -ne 0 ]; then exit 2; fi
exit 0
