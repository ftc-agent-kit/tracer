package org.ftcagentkit.tracer;

/**
 * Turns loop signals into {@code run:loopMs} records. An {@code OpMode} is timed from
 * {@code OpMode.time}, which the SDK sets once before each loop() call. Every
 * {@code telemetry.update()} in one iteration sees the same value, so a team that calls update
 * itself as well as the SDK's own call still yields one sample per loop. A {@code LinearOpMode}
 * has no such field and is timed only from {@link Tracer#loopStart()}. Once loopStart is called
 * in a run, it is the only signal for the rest of the run.
 */
final class LoopClock {
    static final String SOURCE_LOOP_START = "loopStart";
    static final String SOURCE_OPMODE_TIME = "OpMode.time";
    static final String SOURCE_NONE = "none";

    /**
     * The deltas that span start() and the iteration racing the start transition are not loop
     * periods, so the first two after start are dropped.
     */
    private static final int SKIP_AFTER_START = 2;

    private final Recorder recorder;
    private final boolean opModeTimeAvailable;
    private volatile boolean started;
    private volatile boolean explicit;

    private double lastTime = Double.NaN;
    private int toSkip = SKIP_AFTER_START;
    private long lastNs = -1;

    LoopClock(Recorder recorder, boolean opModeTimeAvailable) {
        this.recorder = recorder;
        this.opModeTimeAvailable = opModeTimeAvailable;
    }

    void onStart() {
        started = true;
    }

    /** Called from telemetry.update() with the OpMode's {@code time} field. */
    void onTelemetryUpdate(double opModeTime) {
        if (!opModeTimeAvailable || !started || explicit) return;
        if (opModeTime == lastTime) return;
        double previous = lastTime;
        lastTime = opModeTime;
        if (!(opModeTime > previous)) return;
        if (toSkip > 0) {
            toSkip--;
            return;
        }
        recorder.num(recorder.loopMs, roundToMicrosecond((opModeTime - previous) * 1000.0));
    }

    void onLoopStart() {
        if (!started) return;
        explicit = true;
        long now = System.nanoTime();
        long previous = lastNs;
        lastNs = now;
        if (previous >= 0) recorder.num(recorder.loopMs, roundToMicrosecond((now - previous) / 1e6));
    }

    /** OpMode.time is a double of seconds, so its differences carry float noise past the microsecond. */
    private static double roundToMicrosecond(double ms) {
        return Math.round(ms * 1000.0) / 1000.0;
    }

    String source() {
        if (explicit) return SOURCE_LOOP_START;
        return opModeTimeAvailable ? SOURCE_OPMODE_TIME : SOURCE_NONE;
    }
}
