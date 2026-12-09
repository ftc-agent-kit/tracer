# FTC Tracer

The Tracer records one OpMode run into one Trace file on the Robot Controller. An agent reads the
file over adb. You add one Gradle dependency. You do not edit any OpMode.

It targets FTC SDK 12.0.0 and also builds against 11.1.0 and 11.0.0. The library is Java 8 bytecode with no
dependencies of its own.

The Tracer is released under the MIT License. See [`LICENSE`](LICENSE).

## Install

The library is published to Maven Central as `io.github.ftc-agent-kit:tracer`. In
`build.dependencies.gradle` of the Team Repo, add one line. The FTC template already lists
`mavenCentral()` in its repositories.

```groovy
dependencies {
    implementation 'io.github.ftc-agent-kit:tracer:0.1.0'
}
```

Not proven: this line has not resolved yet. It resolves after the `io.github.ftc-agent-kit`
namespace is verified on the Central Portal and `./gradlew deployCentralPortal` has run once.

That is the whole install. The Robot Controller finds the Tracer through the SDK's
`@OnCreateEventLoop` hook, the same way FTC Dashboard attaches itself.

Until it is published, build the jar here and copy it into the Team Repo.

```sh
./gradlew jar
cp build/libs/tracer-0.1.0.jar <TeamRepo>/TeamCode/libs/
```

Then use `implementation files('libs/tracer-0.1.0.jar')` in `TeamCode/build.gradle`.

To turn the Tracer down or off without a rebuild, see [Modes](#modes). To take it out, follow
step 20 in [For the first robot run](#steps).

## The two calls you may add

Both calls are optional. Both do nothing when no Tracer is attached or no OpMode runs, and
neither throws.

```java
import org.ftcagentkit.tracer.Tracer;

Tracer.log("state", "SCORE");      // text
Tracer.log("headingError", 2.5);   // number
Tracer.log("aligned", true);       // boolean

Tracer.loopStart();                // top of each loop in a LinearOpMode
```

`Tracer.log` records a Team Event. Call it every loop if you like. It only writes when the value
changes.

`Tracer.loopStart()` gives a `LinearOpMode` its loop time. Put it as the first line inside
`while (opModeIsActive())`. An iterative `OpMode` is timed without it.

## What is recorded

| Source | Names | When an entry is written |
|---|---|---|
| Motor commands | `dev:<motor>.setPower`, `.setVelocity`, `.setVelocity.<AngleUnit>`, `.setTargetPosition`, `.setMode`, `.setDirection`, `.setZeroPowerBehavior`, `.motorEnabled` | the value passed changes |
| Motor reads your code makes | `dev:<motor>.getCurrentPosition`, `.getVelocity`, `.getVelocity.<AngleUnit>`, `.getCurrent.<CurrentUnit>` | the returned value changes |
| Servo commands | `dev:<servo>.setPosition`, `.setDirection`, `.pwmEnabled`, `.setPulseWidth` (SDK 12) | the value passed changes |
| CR servo commands | `dev:<crservo>.setPower`, `.setDirection`, `.pwmEnabled`, `.setPulseWidth` (SDK 12) | the value passed changes |
| Driver Station telemetry | `tel:<caption>` for `addData`, `line:<n>` for an `addLine(text)` that is the n-th `addLine` call, with or without text, since the last update or clear | the shown value changes |
| Team Events | `log:<name>` | the value changes |
| Gamepads | `pad1:<field>`, `pad2:<field>` | the field changes, sampled every 20 ms |
| Lifecycle | `run:lifecycle` with value `init`, `start` or `stop` | once each |
| Loop time | `run:loopMs`, milliseconds per loop | every loop after start |
| Failed hardware lookups | `run:lookupFailed` | the failure text changes |

The header lists every configured device, whether or not it is recorded.

Device names are the names in the robot configuration. A device with several names is recorded
under the alphabetically first one. A command value is the value your code passed, before the SDK
clips it or applies direction. A read value is what your code got back.

The gamepad fields are `left_stick_x`, `left_stick_y`, `right_stick_x`, `right_stick_y`,
`left_trigger`, `right_trigger`, `dpad_up`, `dpad_down`, `dpad_left`, `dpad_right`, `a`, `b`, `x`,
`y`, `left_bumper`, `right_bumper`, `left_stick_button`, `right_stick_button`, `back`, `start`,
`guide` and `touchpad`.

### How loop time is measured

For an iterative `OpMode`, the SDK sets `OpMode.time` once before each `loop()`. The Tracer reads
it on each `telemetry.update()`. A new value marks a new loop. Every update in one loop sees the
same value, so your own `telemetry.update()` and the SDK's call count as one loop. The first two
loops after start are left out, because they include `start()`.

For a `LinearOpMode`, the SDK has no per-loop signal. Only `Tracer.loopStart()` times it. Without
the call, the summary says `none`.

## What is not recorded

- Devices of any class other than the SDK's `DcMotorImplEx`, `ServoImplEx` and `CRServoImplEx`.
  This includes IMUs, sensors, odometry computers, cameras, `LynxModule`, voltage sensors,
  custom drivers and subclasses. They work as normal. Their header line says `not recorded`.
- Motor methods not in the table, such as `getPower`, `isBusy`, `setPIDFCoefficients`,
  `setTargetPositionTolerance`, `setPowerFloat` and `setCurrentAlert`. Servo `getPosition`,
  `getPulseWidth`, `scaleRange` and `setPwmRange`. `SdkFactsTest` lists every command the
  Tracer leaves out, so a new one in a future SDK fails the build.
- Telemetry given as a function (`addData(caption, () -> value)`), `Line.addData`, `Item.setValue`,
  `telemetry.log()` and `speak`. The Tracer does not call a team's function, because the SDK calls
  it at a different time.
- FTC Dashboard packets. Captions sent through `MultipleTelemetry` are recorded once, as `tel:`.
- Gamepad presses shorter than 20 ms, rumble and LED. The gamepads are read every 20 ms on the
  Tracer's thread, so a press and release between two reads is missed. One read can also mix
  fields from before and after the SDK's update of the gamepad.
- Anything the hub knows that your code did not ask for. The Tracer makes no hub reads of its own.

## Limits

| Limit | Value | What happens |
|---|---|---|
| Size of one Trace | 64 MiB | Entries and counts stop. A `#truncated` line is written once. The summary is still written after it, so the file can pass the limit by the size of the summary. |
| All Traces together | 512 MiB | Before a run opens its file, the oldest Traces are deleted until the rest total at most 448 MiB. A Trace still being written is never deleted. |
| Names per run | 4096 | Records under further names go to `run:nameOverflow`. |
| Records per 100 ms | 32768 | Extra records are dropped and counted in `#dropped`. |

An entry takes about 30 bytes. A run where 1000 values change every second reaches 64 MiB after
about 35 minutes. A match is far below that.

If the run is cut off without a stop, for example by a power loss, the file has no `#end`. The
Tracer writes every 100 ms and has Android put the file on storage at most once a second, so a
power loss takes at most about the last second. A crash that only restarts the app loses
nothing written.

## Modes

The file `/sdcard/FIRST/tracer/mode` sets how much of each run the Tracer records. The Tracer reads
it at every init, so a change applies from the next init.

| Mode | What is recorded | What the OpMode gets |
|---|---|---|
| `FULL` | Everything in [What is recorded](#what-is-recorded) | The Tracer's `hardwareMap` and `telemetry` |
| `LOG_ONLY` | Lifecycle, gamepads, `Tracer.log` and `Tracer.loopStart` | The SDK's own `hardwareMap` and `telemetry` |
| `OFF` | Nothing. No Trace file is made | The SDK's own `hardwareMap` and `telemetry` |

With no file, the mode is `FULL`. A file that cannot be read, or that names no mode, also means
`FULL`, and logcat gets a warning. The file holds the mode's name, in any case.

`LOG_ONLY` is for a robot where you suspect the Tracer's copies change behavior. The OpMode then
runs on the SDK's objects alone. A `LOG_ONLY` Trace has no `#device` lines and no `dev:` or `tel:`
entries. An iterative OpMode's loop time comes from its `telemetry.update()` calls, so in
`LOG_ONLY` it has a loop time only if it calls `Tracer.loopStart()`.

Set the mode from the Driver Station with the TeleOp **Tracer: Settings and Self-Test**, in the
group `Tracer`. Press init. Dpad up records more, dpad down records less, and each press saves the
mode. Press X to run the self-test, which shows on the Driver Station:

- whether the Tracer is attached,
- whether the folder can be written, and how long a forced write to storage took,
- the free space, and the number and size of the Traces,
- the newest Trace, and whether it ends with `#end`,
- what one record costs on the hub's CPU.

Or set it over adb:

```sh
adb shell 'echo LOG_ONLY > /sdcard/FIRST/tracer/mode'
adb shell rm /sdcard/FIRST/tracer/mode    # back to FULL
```

The Tracer never records the SDK's idle OpMode, manual control from the REV Hardware Client, or
its own settings OpMode, in any mode. They make no Trace and no logcat lines.

## Files on the hub

Traces live in `/sdcard/FIRST/tracer/`. One file per run.

```
<run>-<OpMode name>-<yyyyMMdd>-<HHmmss>.txt
00042-Shooter_TeleOp-20261207-174422.txt
```

The run number has at least five digits. It is one more than the highest run number in the
folder, so it keeps rising after old files are deleted. Two runs never share a number or a file,
even when the next run inits before the last Trace is closed. Until the Robot Controller app
restarts, a number is not used again, even if its file was deleted. In the OpMode name, every character other
than `A-Z`, `a-z`, `0-9` and `_` becomes `_`, and the name is cut to 40 characters. The time is the
hub's clock when init was pressed.

Get the files with `adb pull /sdcard/FIRST/tracer/`, or in a browser, as below.

### Download in a browser

With a laptop on the robot's Wi-Fi, open `http://192.168.43.1:8080/tracer`. That is the Control
Hub's address. The page lists the Traces, newest first, with the run, the OpMode, the size and
whether the Trace has its `#end` line. A Trace without it is still being written, or its run was
cut off. Click a run to open its Trace as text, then save it.

The page only reads. It serves files whose names have the Tracer's own shape from
`/sdcard/FIRST/tracer/` and nothing else. It sends a file when you ask for it and never streams a
run while it is going. Use it in the pits, not during a match.

On a hub, the `file=` path in logcat may read `/storage/emulated/0/FIRST/tracer/...`. That is the
same folder as `/sdcard/FIRST/tracer/`. The SDK builds the path from Android's external storage
folder.

## Logcat

The Tracer writes its lines under the tag `Tracer`.

When the Robot Controller creates its event loop and the Tracer attaches, it writes one info line.
This happens when the app starts and after each Restart Robot.

```
attached folder=<path of the trace folder>
```

An `init` line proves that the Tracer is attached. A missing `attached` line proves something only
if the logcat buffer was not cleared since the app started or since the last Restart Robot. In
that case, no `attached` line and no `not attached` warning means the SDK never found the Tracer.
After `adb logcat -c`, the `attached` line is gone until the next Restart Robot.

A run that is recorded gives three info lines.

```
init run=<n> file=<path> mode=<FULL|LOG_ONLY> opmode=<name>
start run=<n> file=<path> opmode=<name>
stop run=<n> file=<path> entries=<n> bytes=<n> dropped=<n> truncated=<true|false> syncMaxMs=<n|?> opmode=<name>
```

The `init` line comes when the file is open. The `start` line comes when the start entry is
written. The `stop` line comes after the file is closed, so the file is complete when it appears.
It can come up to about 100 ms after the OpMode stops. `start` is missing if the run never started.
`entries` is the number of entry lines. `bytes` is the size of the whole file, `#end` line included.
`syncMaxMs` is the longest that putting the file on storage took in this run, in whole
milliseconds, on the Tracer's thread. It is `?` when storage refused to sync; a warning then
says so, and the file is still written in full.

A run the Tracer could not record ends with a warning and a failed stop line instead.

```
stop run=<n|?> file=<path|?> failed=true opmode=<name>
```

The warning comes first and names the cause. It is `not tracing this run` when the Tracer could not
set up the run, or `writer failed run=<n|?> opmode=<name>` when the file could not be opened or
written. The failed stop line still comes only after the OpMode stops. If the Tracer never hears
that the OpMode stopped, the line comes at the next init or at Restart Robot. `run` and `file` are `?`
when no file was named. Otherwise the file holds what was written before the failure and has no
`#end`. The OpMode runs as it would without the Tracer either way.

A run in mode `OFF` gives an info line at init and a stop line after the OpMode stops. It has no
file. Like the failed stop line, its stop line comes at the next init or at Restart Robot if the
Tracer never hears that the OpMode stopped.

```
off opmode=<name>
stop run=? file=? off=true opmode=<name>
```

To wait for the end of a run, clear the buffer before init, then wait for the stop line. It matches
both the complete and the failed stop line.

```sh
adb logcat -c
# press init, start, stop on the Driver Station
adb logcat -s Tracer:I -e '^stop run=' -m 1
```

The command has no time limit of its own, so give it one. If no stop line has come 10 seconds after
the OpMode was stopped, stop waiting and run `adb logcat -d -s Tracer`. An `init` line for the run
means the Tracer is attached. No `init` line means the run was not recorded. The `adb logcat -c`
above removed the `attached` line, so its absence here proves nothing. To check that the Tracer is
attached before a run, clear the buffer, choose Restart Robot, and look for the `attached` line, as
in steps 6 and 7 of [For the first robot run](#steps). A stop line with `failed=true` means the
run has no complete Trace.

Without `adb logcat -c`, `-m 1` returns the oldest stop line still in the buffer. To match one run,
use its number, as in `-e '^stop run=42 '`.

The Tracer also writes a warning line under the same tag if it cannot attach or cannot record a
device. A warning never stops the OpMode.

## Trace format

A Trace is UTF-8 text. Each line ends with `\n`. Fields are separated by one tab. A value never
contains a tab or a newline. The Tracer turns tab, `\r` and `\n` inside a value into a space.

Lines that start with `#` are header, count, marker or summary lines. Every other line is an entry.

### Header

The header comes first, in this order.

```
#tracer	2
#run	<run number>
#opmode	<OpMode name as the Driver Station shows it>
#opmodeClass	<fully qualified class name>
#opmodeKind	OpMode | LinearOpMode
#mode	FULL | LOG_ONLY
#hubTime	<yyyy-MM-dd HH:mm:ss.SSS Z, the hub clock at init>
#limits	<per-run limit in bytes>	<total limit in bytes>
#columns	ms	name	value
#device	<name>	<SDK class simple name>	recorded | not recorded
```

There is one `#device` line per configured device name, sorted by name. `#tracer` is the format
version. It changes when this grammar changes. Version 2 added `#mode`.

### Entries

```
<ms>	<name>	<value>
```

- `ms` is time since init in milliseconds, with exactly three decimals. Entries are in time order.
- `name` is `<prefix>:<rest>`. The prefix says where the value came from. The same name always
  means the same source.
- `value` is a number, `true`, `false` or text.
  - A whole number prints without a decimal point: `1`, `-3`, `0`. Other numbers use Java's
    `Double.toString`: `0.25`, `1.0E-5`, `NaN`, `Infinity`.
  - Enum values print by name: `RUN_USING_ENCODER`, `REVERSE`, `BRAKE`.
  - Telemetry values are the text the Driver Station would show for `addData(caption, value)`,
    and the formatted text for `addData(caption, format, args)`, made at the moment of the call.
    A number passed to `addData(caption, value)` is written as a number. For
    `addData(caption, null)` the Trace says `null` and the Driver Station shows nothing. The SDK
    makes its own text later, when it sends telemetry. So if your code changes an object between
    `addData` and `telemetry.update()`, the Driver Station shows the later value and the Trace the
    earlier one.
  - Failed lookups read `get <Type> "<name>"`, `tryGet <Type> "<name>"` or
    `mapping.get <Type> "<name>"`. `get` is `hardwareMap.get(Type.class, name)`. `tryGet` is
    `hardwareMap.tryGet`. `mapping.get` is `hardwareMap.dcMotor.get(name)` and the other typed
    mappings. `hardwareMap.get(name)` with no type shows `HardwareDevice`.

An entry is written only when the value differs from the last one written for that name. The
first value of each name is always written.

| Prefix | Source |
|---|---|
| `dev:` | a device command or a read, `dev:<device>.<method>[.<unit>]` |
| `tel:` | a telemetry caption |
| `line:` | a telemetry `addLine(text)`, by its position among all `addLine` calls since the last update or clear, from 1. `addLine()` with no text counts toward the position but writes no entry. |
| `log:` | a Team Event from `Tracer.log` |
| `pad1:`, `pad2:` | a gamepad field |
| `run:` | the Tracer itself: `lifecycle`, `loopMs`, `lookupFailed`, `nameOverflow` |

### Counts

```
#count	<second>	<name>	<calls>
```

`second` counts whole seconds since init, from 0. `calls` is how many times the name was recorded
in that second, changed or not. Each name with at least one call gets a line. Count lines for a
second are written once the second is over, so they appear among the entries of later seconds.

### Truncation marker

```
#truncated	<ms>	<per-run limit in bytes>
```

At most once. After it, the file holds only the summary.

### Summary

The summary comes last, in this order.

```
#summary	<name>	<calls>	<changes>	<last value>
#loop	<source>	<samples>[	<mean ms>	<min ms>	<max ms>]
#lookupFailed	<count>	<failure text>
#dropped	<records dropped>
#faults	<count>[	<first fault>]
#end	<ms>	<entries>	<bytes before this line>
```

- One `#summary` line per name recorded at least once. Their order carries no meaning. `calls`
  counts every record, changed or not. `changes` counts the entries written for the name.
- `#loop` source is `OpMode.time`, `loopStart` or `none`. With no samples, the three times are left
  out.
- One `#lookupFailed` line per distinct failure.
- `#faults` counts Tracer errors that were caught. A fault means a record was lost, never that the
  OpMode was affected.
- `#end` is the last line. A Trace without `#end` is from a run that is still going, was cut off,
  or ended with a failed stop line. `entries` counts the entry lines. `bytes before this line` is
  the size of the file up to the `#end` line, without it.

A sample is in [`samples/sample-trace.txt`](samples/sample-trace.txt), with its logcat lines in
[`samples/sample-logcat.txt`](samples/sample-logcat.txt).

## What the Tracer does to your robot

In mode `FULL`, the Tracer replaces `hardwareMap` and `telemetry` on the OpMode before `init()` runs, and puts them
back after stop. The new `hardwareMap` holds copies of the motors and servos. Each copy sends its
commands to the same hub controller as the original, then records them. Making a copy sends
nothing to the hub. The new `telemetry` passes every call on to the SDK's telemetry, then records
it.

The Tracer makes the copies once and keeps them until Restart Robot, as the SDK keeps its own
devices. A motor your auto keeps in a static field is the same object teleop gets from
`hardwareMap`, and teleop's Trace records it. Before each OpMode's init, the SDK resets each
device's direction, and each servo's `scaleRange`. The Tracer resets the copies the same way, and
sends nothing more to the hub. In modes `LOG_ONLY` and `OFF` the copies record nothing, and the
OpMode gets the SDK's own devices. A device an OpMode kept from a `LOG_ONLY` or `OFF` run is the
SDK's own device, so a later `FULL` run does not record it.

Records go into memory on the OpMode thread. A separate thread writes the file every 100 ms, at a
lower priority than the OpMode thread. The OpMode thread does no file access. Your code never runs
on the Tracer's thread.

Most records allocate nothing. Three kinds of call allocate on your thread:

- `telemetry.addData(caption, format, args)`. The Tracer formats the text, as the SDK does later.
  On a desktop JDK 17, `String.format("%.2f", d)` took 303 ns and allocated 718 bytes. A format
  with three float arguments took 853 ns and allocated 1361 bytes.
- `telemetry.addData(caption, value)` when the value is an object other than a String, a boxed
  number, a Boolean, a Character or an enum. The Tracer calls the object's `toString()` and keeps
  the text.
- The first record under a new name, which stores the name.

Device commands and reads, `addLine(text)`, `Tracer.log` and every other `addData(caption, value)`
allocate nothing.

The SDK alone runs an object's `toString()` and a format once per transmit, which is every 250 ms
by default. With the Tracer, they also run once per `addData` call, on your thread. A loop that
calls `addData` every 5 ms runs them about 50 times as often. If a device's `toString()` reads the
hardware, that device is read every loop. After the Trace is truncated, after the writer fails, and
after stop, the Tracer no longer makes this text.

If the Tracer cannot copy a device, your code gets the original device, unrecorded. If the Tracer
fails while recording, it counts a fault and carries on. Hub commands and Driver Station telemetry
are the same with and without the Tracer.

Three things can differ.

- Code that casts `telemetry` to the SDK's `TelemetryImpl` gets a `ClassCastException`. Casting to
  the `Telemetry` interface is fine.
- The SDK's warning about one config entry being used through two different drivers does not
  appear.
- `hardwareMap.getAll(...)` takes its order from a `HashSet` in the SDK, so the copies can come
  back in a different order than the SDK's own devices would. The order stays the same until
  Restart Robot, with or without the Tracer (read from the SDK's code, not yet seen on a hub).

## For the first robot run

This section is for the teammates who run the Tracer on a Control Hub for the first time. Nothing
here has run on a hub yet. Everything below was tested on a desktop JVM against the SDK's own
OpMode, telemetry and hardware map classes, with a fake hub controller.

Do the steps twice: once on a Team Repo at SDK 11.1.0, and once on a Team Repo at SDK 12.0.0. The
SDK version is in `build.dependencies.gradle`, on the `org.firstinspires.ftc:RobotCore` line. Keep
the two sets of results apart, and name the SDK version on each. Only SDK 12.0.0 has
`setPulseWidth`: in that run, if an OpMode calls it, check that the Trace has
`dev:<servo>.setPulseWidth`.

### Steps

1. Check that the Team Repo has no other copy of a Tracer hook. Search it for `TracerHook` and
   `org.ftcagentkit.tracer`. Remove any copy that is not the jar from step 2, such as a source
   file from an earlier prototype. Two hooks would each record every run.
2. Build the jar here with `./gradlew jar`. Copy `build/libs/tracer-0.1.0.jar` into
   `TeamCode/libs/` of the Team Repo. Add `implementation files('libs/tracer-0.1.0.jar')` to
   `TeamCode/build.gradle`. Change no OpMode.
3. Install the Robot Controller app from Android Studio as usual. Connect over adb.
4. Before any run, put the robot on blocks so that its wheels are off the ground and every
   mechanism can move freely. Keep it on blocks for every step below. Keep hands clear of the
   wheels and mechanisms during every run, init included, because init can move servos.
5. In a second terminal, start a live capture of the `Tracer` tag and leave it running for the
   whole session: `adb logcat -s Tracer > tracer-live.txt`. A busy hub can push old lines out of
   the logcat buffer before you save it, and this capture keeps them.
6. Run `adb logcat -c`.
7. On the Driver Station, choose Restart Robot and wait until it is ready again. Check that
   `tracer-live.txt` now holds a line `attached folder=...`. Then run **Tracer: Settings and
   Self-Test**, press init, set the mode to `LOG_ONLY` with dpad down, press X, and write down
   every self-test line. Press stop. This is the go or no-go check. If the
   line is not there, do not press init. Run `adb logcat -d > logcat-0.txt`, take the Tracer out
   as in step 20, and send back what you have. This stop is for this test only. In a team's normal
   use a failed attach registers nothing, so the Kit's tracer skill goes on without the Tracer.
8. Pick an iterative TeleOp that drives motors and servos and shows telemetry. Run it once in
   `LOG_ONLY`: press init, wait 3 seconds, press stop, and check that `tracer-live.txt` has an
   `init` line with `mode=LOG_ONLY` and a `stop` line. Then set the mode back to `FULL` in the
   settings OpMode. Press init. Wait
   3 seconds. Check that the Driver Station telemetry looks as it does without the Tracer. Press
   stop without pressing start. Run `adb logcat -d > logcat-0.txt`. Go on only if the telemetry
   looked normal, nothing moved that does not move at init without the Tracer, and
   `tracer-live.txt` has an `init` line and a `stop` line for this run. If any check fails, take
   the Tracer out as in step 20.
9. Run `adb logcat -c`.
10. With the same TeleOp, press init. Wait 3 seconds. Press start. Drive with the sticks for
    about 30 seconds, with the robot still on blocks. Press A at least once. Press stop.
11. Run `adb logcat -d > logcat-1.txt`. This saves every tag, so it also holds class-loading errors,
    OpMode crashes and SDK messages about the hook.
12. Pick a `LinearOpMode` and repeat steps 9 to 11, saving `logcat-2.txt`.
13. Add `Tracer.loopStart();` as the first line inside that OpMode's `while (opModeIsActive())`.
    Reinstall. Repeat steps 9 to 11, saving `logcat-3.txt`.
14. On the Driver Station, choose Restart Robot. Run any OpMode once more, saving `logcat-4.txt`.
    If you have the REV Hardware Client, also start manual control once, then check that
    `tracer-live.txt` has no line for it and that no new Trace appeared.
15. Run `adb logcat -c`, press init, start and stop on any OpMode, then run
    `adb logcat -s Tracer:I -e '^stop run=' -m 1`. Note whether it printed the stop line and
    returned by itself. Then save `logcat-5.txt` as in step 11.
16. If the Team Repo has an autonomous and a TeleOp that share motors through a static field, run
    the autonomous (init, start, wait 5 seconds, stop), then the TeleOp (init, start, drive for 10
    seconds, stop). Check that the robot drives in the TeleOp exactly as it does without the
    Tracer, and that the TeleOp's Trace has `dev:` entries for those motors.
17. Press init and start on any TeleOp. Drive with the sticks, and after about 20 seconds unplug
    the robot's battery. Write down how many seconds after start you unplugged it. Plug the
    battery back in and wait for the Robot Controller app.
18. Stop the live capture from step 5 with Ctrl+C.
19. Run `adb pull /sdcard/FIRST/tracer/`. Then connect a laptop to the robot's Wi-Fi, open
    `http://192.168.43.1:8080/tracer` and save the newest Trace from there as `web-trace.txt`.
20. To take the Tracer out, first remove every `Tracer.` call and every
    `import org.ftcagentkit.tracer.Tracer;` from the Team Repo, such as the `Tracer.loopStart();`
    line from step 13. The build fails while any is left. Then delete the
    `implementation files('libs/tracer-0.1.0.jar')` line from `TeamCode/build.gradle` and delete
    `TeamCode/libs/tracer-0.1.0.jar`. If you installed it from Maven Central, delete the
    `implementation 'io.github.ftc-agent-kit:tracer:...'` line instead. Then reinstall the Robot
    Controller app. After the app starts, logcat has no `attached` line. The Trace files stay in
    `/sdcard/FIRST/tracer/` until you delete them.

### What to send back

- The pulled `tracer` folder and `web-trace.txt` from step 19.
- `tracer-live.txt`, the six `logcat-*.txt` files (`logcat-0.txt` to `logcat-5.txt`) and the
  output of step 15.
- Whether step 7 found the `attached` line, and the self-test lines from step 7.
- For step 16, whether the robot drove the same. For step 17, the seconds you wrote down.
- The SDK version of the Team Repo.
- What step 1 found.
- The source of the OpModes you ran.
- One line per run on what you did and when, for example "init, waited 3 s, held right trigger,
  pressed A twice".
- Whether the robot moved and the Driver Station telemetry looked exactly as it does without the
  Tracer.
- Any line from `adb logcat -d -s Tracer:W`.

### Claims not yet proven on hardware

- The SDK finds the hook in a library jar inside the APK. FTC Dashboard 0.4.16 attaches with the
  same annotation from a library, so this is likely.
- After Restart Robot, each run is recorded once, not twice.
- The SDK tells the Tracer that an OpMode stopped before it inits the next OpMode, and before it
  attaches the Tracer again after Restart Robot. The OpMode manager's order is read from the SDK
  11.0.0 and 12.0.0 bytecode. The Restart Robot order is read from `requestRobotRestart` and
  `requestRobotSetup` in
  `FtcRobotController/src/main/java/org/firstinspires/ftc/robotcontroller/internal/FtcRobotControllerActivity.java`,
  which is source in the team's project. A team that edits that file can change the order. If
  another listener's stop hook throws, the SDK may skip the Tracer's, and the event loop ends. No
  next init follows. The stop line then comes at Restart Robot, or never if the app dies.
- `/sdcard/FIRST/tracer/` can be created and written by the Robot Controller app. The self-test
  checks this.
- The SDK lists **Tracer: Settings and Self-Test** on the Driver Station from a library jar. Its
  registration method has the shape SDK 12.0.0's scan accepts, but the scan itself needs Android
  and has not run.
- Manual control from the REV Hardware Client runs as the SDK's `ManualControlOpMode`, so it makes
  no Trace.
- The motor and servo copies drive the real Lynx controllers exactly like the originals. On the
  desktop the hub calls matched call for call, also for an auto and a teleop that share devices
  through a static field.
- The SDK resets its devices before each OpMode's init, and the copies' reset matches it.
  `SdkFactsTest` reads this order and each reset from the SDK the build compiles against, and the
  tests run the SDK's own reset.
- `OpMode.time` gives one loop-time sample per loop on the hub.
- The hub's `logcat` supports `-e` and `-m` together, and the stop line matches.
- The cost on the hub's CPU. The desktop benchmark is in `bench/results.txt`. The self-test
  measures one record on the hub. Other hub numbers are unknown.
- The cost per loop on the hub for `addData` with a format or an object.
- A Trace keeps everything up to about a second before a power loss. Step 17 checks this.
- The writer thread at nice 5 keeps up on a busy hub. Nice 10 and above would also put it in
  Android's background cgroup, which is why the Tracer stays below that.
- The SDK serves `/tracer` from a library jar. Its registration method has the shape SDK 12.0.0's
  scan accepts for `@WebHandlerRegistrar`, the annotation FTC Dashboard also uses. Step 19 checks
  this.
- The hardware map copy reads two of the SDK's own fields by reflection, to keep the configured
  order of devices. Android allows this for SDK classes, which ship inside the app. If it fails,
  logcat shows `not tracing this run` and a failed stop line, and the OpMode runs untraced.

## Build and test

```sh
./gradlew build                     # compiles against SDK 12.0.0, runs the tests, builds the jars
./gradlew build -PftcSdk=11.1.0     # the same against SDK 11.1.0
./gradlew build -PftcSdk=11.0.0     # the same against SDK 11.0.0
./gradlew bench                     # desktop benchmark, writes bench/results.txt
./gradlew sampleTrace               # writes samples/sample-trace.txt and samples/sample-logcat.txt
./gradlew deployLocal               # writes the unsigned release to ~/.m2, to check the POM
./gradlew deployCentralPortal       # signs and uploads the release to Maven Central
```

`deployCentralPortal` reads `MVN_GPG_KEY`, `MVN_GPG_PASSWORD`, `CENTRAL_USERNAME` and
`CENTRAL_PASSWORD` from environment variables, Gradle properties or `local.properties`, in that
order. The last two are a user token of the Central Portal account that owns the
`io.github.ftc-agent-kit` namespace. Other tasks never read them. Raise `version` in `build.gradle` before each release.

The build needs JDK 17 and downloads the FTC SDK AARs from Maven Central. The tests use FTC
Dashboard's real `MultipleTelemetry` from `maven.brott.dev`. Test-only stand-ins for a few Android
classes, and for the SDK's `Device`, live under `src/test/java`.
