package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.SdkLifecycle;
import com.qualcomm.robotcore.hardware.Gamepad;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.qualcomm.robotcore.robocol.TelemetryMessage;

import org.firstinspires.ftc.robotcore.internal.opmode.OpModeServices;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Plays the Robot Controller for one OpMode: it calls the Tracer's listener and the SDK's OpMode
 * hooks in the order {@code OpModeManagerImpl} does, on a fake hub, and collects what the Driver
 * Station would have been sent.
 */
final class Harness {
    final FakeHub hub = new FakeHub();
    final HardwareMap configured = hub.configuredMap();
    final Gamepad latest1 = new Gamepad();
    final Gamepad latest2 = new Gamepad();
    final List<Map<String, String>> sentToDriverStation = new ArrayList<>();
    final Session session;
    private final boolean traced;
    volatile String opModeName = "Test OpMode";
    /** When set, asking the manager for the OpMode name throws this, which makes the Tracer skip the run. */
    volatile RuntimeException opModeNameFailure;

    private final OpModeServices services = new OpModeServices() {
        @Override public void refreshUserTelemetry(TelemetryMessage telemetry, double sInterval) {
            synchronized (sentToDriverStation) {
                sentToDriverStation.add(new TreeMap<>(telemetry.getDataStrings()));
            }
        }

        @Override public void requestOpModeStop(OpMode opModeToStopIfActive) {
        }
    };

    Harness(File dir) {
        this(dir, TraceFiles.DEFAULT_RUN_LIMIT, TraceFiles.DEFAULT_TOTAL_LIMIT, true, LogSink.LOGCAT);
    }

    Harness(File dir, long runLimit, long totalLimit, boolean traced) {
        this(dir, runLimit, totalLimit, traced, LogSink.LOGCAT);
    }

    Harness(File dir, long runLimit, long totalLimit, boolean traced, LogSink log) {
        this.session = new Session(new TraceFiles(dir, runLimit, totalLimit), log, () -> {
            RuntimeException failure = opModeNameFailure;
            if (failure != null) throw failure;
            return opModeName;
        });
        this.traced = traced;
    }

    void init(OpMode opMode) {
        SdkLifecycle.prepare(opMode, configured, services, latest1, latest2);
        SdkLifecycle.resetHardware(opMode, configured);
        if (traced) session.onOpModePreInit(opMode);
        SdkLifecycle.init(opMode);
    }

    void start(OpMode opMode) {
        if (traced) session.onOpModePreStart(opMode);
        SdkLifecycle.start(opMode);
    }

    void stop(OpMode opMode) {
        SdkLifecycle.stop(opMode);
        if (traced) session.onOpModePostStop(opMode);
    }

    /**
     * Stops as {@code stopActiveOpMode()} does: it stops the OpMode and tells the listeners, then
     * the swap to the default OpMode on the next event-loop iteration does both again.
     */
    void stopTwice(OpMode opMode) {
        stop(opMode);
        SdkLifecycle.requestStop(opMode);
        if (traced) session.onOpModePostStop(opMode);
    }

    TraceFile trace() throws Exception {
        Run run = session.run();
        if (!run.writer.awaitDone(5000)) throw new AssertionError("writer did not finish");
        return TraceFile.read(run.writer.opened().file);
    }

    List<Map<String, String>> sent() {
        synchronized (sentToDriverStation) {
            return new ArrayList<>(sentToDriverStation);
        }
    }

    static void await(OpMode opMode, java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (!condition.getAsBoolean()) {
            SdkLifecycle.throwIfFailed(opMode);
            if (System.currentTimeMillis() > deadline) throw new AssertionError("timed out");
            Thread.sleep(2);
        }
    }
}
