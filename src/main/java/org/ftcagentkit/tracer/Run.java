package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.HardwareMap;

import org.firstinspires.ftc.robotcore.external.Telemetry;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** One traced OpMode run, from init to stop. */
final class Run {
    /** The run that {@link Tracer#log} records into; null when no OpMode is being traced. */
    static volatile Run current;

    final OpMode opMode;
    final Recorder recorder;
    final LoopClock loop;
    final TraceWriter writer;
    private final Telemetry originalTelemetry;
    private final HardwareMap originalHardwareMap;
    private final TracingTelemetry telemetry;
    private final TracingHardwareMap hardwareMap;

    private Run(OpMode opMode, Recorder recorder, LoopClock loop, TraceWriter writer,
                Telemetry originalTelemetry, HardwareMap originalHardwareMap,
                TracingTelemetry telemetry, TracingHardwareMap hardwareMap) {
        this.opMode = opMode;
        this.recorder = recorder;
        this.loop = loop;
        this.writer = writer;
        this.originalTelemetry = originalTelemetry;
        this.originalHardwareMap = originalHardwareMap;
        this.telemetry = telemetry;
        this.hardwareMap = hardwareMap;
    }

    /** The SDK's own hardware map under the OpMode's, which a reused OpMode may still hold from its last run. */
    static HardwareMap originalHardwareMap(OpMode opMode) {
        HardwareMap map = opMode.hardwareMap;
        return map instanceof TracingHardwareMap ? ((TracingHardwareMap) map).original : map;
    }

    /**
     * Builds every piece first and only then assigns the OpMode's fields, so a failure while
     * building leaves the OpMode exactly as the SDK set it up. {@code tracingMap} is the
     * session's copy of the OpMode's hardware map, or null to leave the hardware map alone.
     */
    static Run begin(OpMode opMode, String opModeName, TracerMode mode, TracingHardwareMap tracingMap, TraceFiles files,
                     int batchCapacity, int maxNames, LogSink log)
            throws Exception {
        Telemetry tel = opMode.telemetry;
        Telemetry innerTelemetry = tel instanceof TracingTelemetry ? ((TracingTelemetry) tel).inner : tel;
        HardwareMap originalMap = originalHardwareMap(opMode);

        Recorder recorder = new Recorder(batchCapacity, maxNames);
        boolean linear = opMode instanceof LinearOpMode;
        boolean wrap = mode.wrapsOpMode();
        // OpMode.time is read from telemetry.update(), so without the wrapper an OpMode has no loop signal.
        LoopClock loop = new LoopClock(recorder, wrap && !linear && innerTelemetry != null);
        if (tracingMap != null) tracingMap.bind(recorder);
        try {
            TracingTelemetry tracingTelemetry = !wrap || innerTelemetry == null ? null
                    : new TracingTelemetry(innerTelemetry, recorder, loop, linear ? null : opMode);

            List<RunHeader.Device> devices = tracingMap == null ? new ArrayList<>() : new ArrayList<>(tracingMap.devices());
            Collections.sort(devices, (a, b) -> a.name.compareTo(b.name));
            RunHeader header = new RunHeader(opModeName, opMode.getClass().getName(),
                    linear ? "LinearOpMode" : "OpMode", mode, System.currentTimeMillis(), devices);
            TraceWriter writer = new TraceWriter(recorder, batchCapacity, files, header,
                    new GamepadSampler(opMode, recorder), loop, log);
            Run run = new Run(opMode, recorder, loop, writer, innerTelemetry, originalMap, tracingTelemetry, tracingMap);
            recorder.text(recorder.lifecycle, Recorder.INIT);
            writer.start();
            if (tracingMap != null) opMode.hardwareMap = tracingMap;
            if (tracingTelemetry != null) opMode.telemetry = tracingTelemetry;
            current = run;
            return run;
        } catch (Throwable t) {
            if (tracingMap != null) tracingMap.unbind(recorder);
            throw t;
        }
    }

    void start() {
        loop.onStart();
        recorder.text(recorder.lifecycle, Recorder.START);
    }

    /** Returns at once; the writer finishes the file on its own thread. */
    void stop() {
        recorder.text(recorder.lifecycle, Recorder.STOP);
        recorder.stopAccepting();
        if (hardwareMap != null) hardwareMap.unbind(recorder);
        if (current == this) current = null;
        if (telemetry != null && opMode.telemetry == telemetry) opMode.telemetry = originalTelemetry;
        if (hardwareMap != null && opMode.hardwareMap == hardwareMap) opMode.hardwareMap = originalHardwareMap;
        writer.requestStop();
    }
}
