package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;
import com.qualcomm.robotcore.hardware.HardwareMap;

import org.firstinspires.ftc.ftccommon.internal.manualcontrol.ManualControlOpMode;

import java.util.function.Supplier;

/**
 * Listens to the OpMode manager and runs one {@link Run} per OpMode. The SDK calls these methods
 * on its event-loop thread. A Tracer failure is logged and swallowed here, so the OpMode runs
 * as it would without the Tracer.
 */
final class Session implements OpModeManagerNotifier.Notifications {
    static final int BATCH_CAPACITY = 1 << 15;
    static final int MAX_NAMES = 4096;

    private final TraceFiles files;
    private final LogSink log;
    private final Supplier<String> activeOpModeName;
    private final int batchCapacity;
    private final int maxNames;
    private Run run;
    /** The copy of the SDK's hardware map, kept as long as the SDK keeps the map; null until a FULL run needs it. */
    private TracingHardwareMap tracingMap;
    /** An OpMode that runs untraced, because its run could not be set up or the mode is OFF, until its stop is logged. */
    private OpMode untraced;
    private String untracedStopLine;

    Session(TraceFiles files, LogSink log, Supplier<String> activeOpModeName) {
        this(files, log, activeOpModeName, BATCH_CAPACITY, MAX_NAMES);
    }

    Session(TraceFiles files, LogSink log, Supplier<String> activeOpModeName, int batchCapacity, int maxNames) {
        this.files = files;
        this.log = log;
        this.activeOpModeName = activeOpModeName;
        this.batchCapacity = batchCapacity;
        this.maxNames = maxNames;
    }

    /** The run in progress, or the last one until the next init. For tests. */
    synchronized Run run() {
        return run;
    }

    @Override public synchronized void onOpModePreInit(OpMode opMode) {
        String name = null;
        try {
            close();
            if (opMode instanceof OpModeManagerImpl.DefaultOpMode) return;
            // OpModeManagerImpl resets its own devices just before this call, for every OpMode but the default.
            if (tracingMap != null) tracingMap.resetForOpMode();
            if (!isTeamOpMode(opMode)) return;
            name = activeOpModeName.get();
            if (name == null) name = opMode.getClass().getSimpleName();
            TracerMode mode = TracerMode.read(files.dir, log);
            if (mode == TracerMode.OFF) {
                untraced = opMode;
                untracedStopLine = offStopLine(name);
                log.info("off opmode=" + name);
                return;
            }
            run = Run.begin(opMode, name, mode, mode.wrapsOpMode() ? tracingMapFor(opMode) : null, files,
                    batchCapacity, maxNames, log);
        } catch (Throwable t) {
            run = null;
            untraced = opMode;
            untracedStopLine = TraceWriter.failedStopLine(null, name == null ? opMode.getClass().getSimpleName() : name);
            warn("not tracing this run", t);
        }
    }

    /**
     * The SDK's idle OpMode, the REV Hardware Client's manual control and the Tracer's own settings
     * OpMode are not the team's runs, so they get no Trace and no logcat lines.
     */
    static boolean isTeamOpMode(OpMode opMode) {
        return !(opMode instanceof OpModeManagerImpl.DefaultOpMode
                || opMode instanceof ManualControlOpMode
                || opMode instanceof TracerSettings);
    }

    /** The session's copy of the OpMode's hardware map, made again only if the SDK's map changed. */
    private TracingHardwareMap tracingMapFor(OpMode opMode) throws ReflectiveOperationException {
        HardwareMap original = Run.originalHardwareMap(opMode);
        if (original == null) return null;
        if (tracingMap == null || tracingMap.original != original) tracingMap = new TracingHardwareMap(original, log);
        return tracingMap;
    }

    static String offStopLine(String opModeName) {
        return "stop run=? file=? off=true opmode=" + opModeName;
    }

    @Override public synchronized void onOpModePreStart(OpMode opMode) {
        try {
            if (run != null && run.opMode == opMode) run.start();
        } catch (Throwable t) {
            warn("start not recorded", t);
        }
    }

    @Override public synchronized void onOpModePostStop(OpMode opMode) {
        try {
            if (run != null && run.opMode == opMode) run.stop();
            if (untraced == opMode) endUntraced();
        } catch (Throwable t) {
            warn("stop not recorded", t);
        }
    }

    /**
     * Ends a run left open, traced or not, for example when the event loop is recreated mid-run or
     * the next init comes without a stop.
     */
    synchronized void close() {
        endUntraced();
        if (run != null && Run.current == run) run.stop();
    }

    /** Logs the stop line of the untraced OpMode, once. */
    private void endUntraced() {
        if (untraced == null) return;
        untraced = null;
        try {
            log.info(untracedStopLine);
        } catch (Throwable ignored) {
            // Logging is the last resort; nothing is left to report to.
        }
    }

    private void warn(String message, Throwable t) {
        try {
            log.warn(message, t);
        } catch (Throwable ignored) {
            // Logging is the last resort; nothing is left to report to.
        }
    }
}
