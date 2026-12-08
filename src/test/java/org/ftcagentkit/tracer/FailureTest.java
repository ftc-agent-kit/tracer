package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;
import com.qualcomm.robotcore.eventloop.opmode.SdkLifecycle;
import com.qualcomm.robotcore.hardware.DcMotorEx;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** When the Tracer or the OpMode fails, the OpMode runs as without the Tracer and logcat still ends the run. */
public class FailureTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    /** First line of each Tracer logcat message; a warning carries its stack trace after it. */
    private static List<String> logcat() {
        List<String> out = new ArrayList<>();
        for (String l : android.util.Log.tracerLines()) out.add(l.split("\n")[0]);
        return out;
    }

    private static long motorPowerCalls(Harness h) {
        return h.hub.calls().stream().filter(c -> c.contains("setMotorPower")).count();
    }

    @Test public void aWriterThatCannotCreateItsFolderEndsTheRunWithAFailedStopLine() throws Exception {
        File notAFolder = tmp.newFile("blocker");
        Harness h = new Harness(new File(notAFolder, "tracer"));
        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 20);
        List<String> beforeStop = logcat();
        h.stop(op);
        assertTrue(h.session.run().writer.awaitDone(5000));

        assertTrue("the OpMode still drove the motor", motorPowerCalls(h) > 0);
        assertEquals(1, beforeStop.size());
        assertTrue(beforeStop.get(0), beforeStop.get(0).startsWith("writer failed run=? opmode=Test OpMode"));
        List<String> lines = logcat();
        assertEquals(2, lines.size());
        assertEquals("stop run=? file=? failed=true opmode=Test OpMode", lines.get(1));
        assertFalse(op.telemetry instanceof TracingTelemetry);
        assertFalse(op.hardwareMap instanceof TracingHardwareMap);
    }

    /**
     * A card that lets the Tracer create its Trace file, then turns that file into a folder before
     * the Tracer can open it. {@code TraceFiles.next} reads the folder's path once more after the
     * create, which is where the swap happens.
     */
    @SuppressWarnings("serial")
    static final class FileTurnsIntoAFolder extends File {
        private boolean swapped;

        FileTurnsIntoAFolder(File path) {
            super(path.getPath());
        }

        @Override public String getAbsolutePath() {
            synchronized (this) {
                File[] made = swapped ? null : super.listFiles();
                if (made != null && made.length == 1 && made[0].isFile()) {
                    swapped = made[0].delete() && made[0].mkdir();
                }
            }
            return super.getAbsolutePath();
        }
    }

    @Test public void aClaimedFileThatCannotBeOpenedIsNamedInTheFailureLines() throws Exception {
        File dir = new FileTurnsIntoAFolder(new File(tmp.getRoot(), "tracer"));
        Harness h = new Harness(dir);
        RunNumberTest.Idle op = new RunNumberTest.Idle();
        h.init(op);
        h.stop(op);
        assertTrue(h.session.run().writer.awaitDone(5000));
        File[] left = dir.getAbsoluteFile().listFiles();
        assertNotNull(left);
        assertEquals(1, left.length);
        assertTrue("the claimed name is now a folder", left[0].isDirectory());

        RunNumberTest.Idle next = new RunNumberTest.Idle();
        h.init(next);
        h.stop(next);
        assertNotNull("the next run is traced", h.trace().end);

        List<String> lines = logcat();
        assertEquals(4, lines.size());
        assertEquals("writer failed run=1 opmode=Test OpMode", lines.get(0));
        assertEquals("stop run=1 file=" + left[0].getPath() + " failed=true opmode=Test OpMode", lines.get(1));
        assertTrue(lines.get(2), lines.get(2).startsWith("init run=2 "));
        assertTrue(lines.get(3), lines.get(3).startsWith("stop run=2 "));
    }

    /** On Android an exception that leaves any thread ends the app, OpMode included. */
    @Test public void aWriterFailureWhileLoggingFailsLeavesNoExceptionOnItsThread() throws Exception {
        LogSink broken = new LogSink() {
            @Override public void info(String message) {
                throw new IllegalStateException("logcat broken");
            }

            @Override public void warn(String message, Throwable t) {
                throw new IllegalStateException("logcat broken");
            }
        };
        List<Throwable> escaped = new ArrayList<>();
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, t) -> {
            synchronized (escaped) {
                escaped.add(t);
            }
        });
        try {
            File notAFolder = tmp.newFile("blocker");
            Harness h = new Harness(new File(notAFolder, "tracer"), TraceFiles.DEFAULT_RUN_LIMIT,
                    TraceFiles.DEFAULT_TOTAL_LIMIT, true, broken);
            IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
            h.init(op);
            h.start(op);
            Harness.await(op, () -> op.loops.get() >= 20);
            h.stop(op);
            assertTrue(h.session.run().writer.awaitDone(5000));
            Thread.sleep(3 * TraceWriter.TICK_MS);

            assertTrue("the OpMode still drove the motor", motorPowerCalls(h) > 0);
            synchronized (escaped) {
                assertEquals(new ArrayList<Throwable>(), escaped);
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous);
        }
    }

    @Test public void aRunTheTracerCannotSetUpEndsWithAFailedStopLine() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        h.opModeNameFailure = new IllegalStateException("no name");
        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 20);
        List<String> beforeStop = logcat();
        h.stop(op);

        assertSame("the OpMode got the configured map", h.configured, op.hardwareMap);
        assertTrue("the OpMode still drove the motor", motorPowerCalls(h) > 0);
        assertEquals(1, beforeStop.size());
        assertEquals("not tracing this run", beforeStop.get(0));
        assertEquals(Arrays.asList("not tracing this run", "stop run=? file=? failed=true opmode=ShooterTeleOp"), logcat());
    }

    @Test public void anUntracedRunEndsWithAFailedStopLineWhenTheNextInitComesBeforeItsStop() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        h.opModeNameFailure = new IllegalStateException("no name");
        RunNumberTest.Idle untraced = new RunNumberTest.Idle();
        h.init(untraced);
        h.opModeNameFailure = null;
        IterativeOpModeTraceTest.ShooterTeleOp next = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(next);
        h.stop(next);
        TraceFile t = h.trace();
        h.session.onOpModePostStop(untraced);

        assertNotNull("the next run is traced", t.end);
        List<String> lines = logcat();
        assertEquals(4, lines.size());
        assertEquals("not tracing this run", lines.get(0));
        assertEquals("stop run=? file=? failed=true opmode=Idle", lines.get(1));
        assertTrue(lines.get(2), lines.get(2).startsWith("init run=1 "));
        assertTrue(lines.get(3), lines.get(3).startsWith("stop run=1 "));
    }

    @Test public void anUntracedRunEndsWithAFailedStopLineWhenRestartRobotComesBeforeItsStop() {
        TracerHookTest.Manager manager = new TracerHookTest.Manager();
        File folder = new File(tmp.getRoot(), "tracer");
        TracerHook.attach(manager, () -> {
            throw new IllegalStateException("no name");
        }, folder, LogSink.LOGCAT);
        OpModeManagerNotifier.Notifications old = manager.listener;
        RunNumberTest.Idle untraced = new RunNumberTest.Idle();
        old.onOpModePreInit(untraced);
        TracerHook.attach(new TracerHookTest.Manager(), () -> "Next", folder, LogSink.LOGCAT);
        old.onOpModePostStop(untraced);

        String attached = "attached folder=" + folder.getPath();
        assertEquals(Arrays.asList(attached, "not tracing this run", "stop run=? file=? failed=true opmode=Idle", attached),
                logcat());
    }

    static final class ThrowsInInit extends OpMode {
        @Override public void init() {
            hardwareMap.get(DcMotorEx.class, "shooter").setPower(0.3);
            telemetry.addData("status", "starting");
            throw new IllegalStateException("team bug in init");
        }

        @Override public void loop() {
        }
    }

    @Test public void anOpModeThatThrowsInInitGetsItsFieldsBackAndACompleteTrace() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        ThrowsInInit op = new ThrowsInInit();
        h.init(op);
        // The manager finds the exception on a later event-loop iteration, then stops the OpMode
        // without rethrowing and tells its listeners.
        long deadline = System.currentTimeMillis() + 5000;
        while (true) {
            try {
                SdkLifecycle.throwIfFailed(op);
            } catch (IllegalStateException expected) {
                break;
            }
            if (System.currentTimeMillis() > deadline) throw new AssertionError("init did not fail");
            Thread.sleep(2);
        }
        SdkLifecycle.requestStop(op);
        h.session.onOpModePostStop(op);
        TraceFile t = h.trace();

        assertSame(h.configured, op.hardwareMap);
        assertFalse(op.telemetry instanceof TracingTelemetry);
        assertEquals(Arrays.asList("init", "stop"), t.values("run:lifecycle"));
        assertEquals(Arrays.asList("0.3"), t.values("dev:shooter.setPower"));
        assertEquals(Arrays.asList("starting"), t.values("tel:status"));
        assertEquals(0, t.faults);
        assertNotNull("the Trace is complete", t.end);
        List<String> lines = logcat();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0), lines.get(0).startsWith("init run=1 "));
        assertTrue(lines.get(1), lines.get(1).startsWith("stop run=1 "));
    }
}
