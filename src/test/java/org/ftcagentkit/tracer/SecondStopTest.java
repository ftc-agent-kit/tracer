package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The SDK tells listeners about one stop twice: {@code stopActiveOpMode()} stops the OpMode, then
 * the swap to the default OpMode stops the same OpMode again. Restart Robot can send the second
 * one from another thread. Each run still ends with one stop line and one stop entry.
 */
public class SecondStopTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    private static List<String> logcat() {
        List<String> out = new ArrayList<>();
        for (String l : android.util.Log.tracerLines()) out.add(l.split("\n")[0]);
        return out;
    }

    private static IterativeOpModeTraceTest.ShooterTeleOp runAndStopTwice(Harness h) throws Exception {
        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 5);
        h.stopTwice(op);
        return op;
    }

    @Test public void aTracedRunStoppedTwiceHasOneStopLineAndOneStopEntry() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        IterativeOpModeTraceTest.ShooterTeleOp op = runAndStopTwice(h);
        TraceFile t = h.trace();

        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        assertEquals(0, t.faults);
        List<String> lines = logcat();
        assertEquals(3, lines.size());
        assertTrue(lines.get(2), lines.get(2).startsWith("stop run=1 "));
        assertFalse(op.telemetry instanceof TracingTelemetry);
        assertFalse(op.hardwareMap instanceof TracingHardwareMap);
    }

    @Test public void aSecondStopFromAnotherThreadAddsNothing() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 5);
        Thread restart = new Thread(() -> h.session.onOpModePostStop(op), "restart-robot");
        h.stop(op);
        restart.start();
        restart.join(5000);
        TraceFile t = h.trace();

        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        assertEquals(3, logcat().size());
    }

    @Test public void untracedRunsStoppedTwiceEachLogOneFailedStopLine() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        h.opModeNameFailure = new IllegalStateException("no name");
        runAndStopTwice(h);
        runAndStopTwice(h);
        h.opModeNameFailure = null;
        runAndStopTwice(h);
        TraceFile t = h.trace();

        List<String> lines = logcat();
        assertEquals(7, lines.size());
        assertEquals("not tracing this run", lines.get(0));
        assertEquals("stop run=? file=? failed=true opmode=ShooterTeleOp", lines.get(1));
        assertEquals("not tracing this run", lines.get(2));
        assertEquals("stop run=? file=? failed=true opmode=ShooterTeleOp", lines.get(3));
        assertTrue(lines.get(4), lines.get(4).startsWith("init run=1 "));
        assertTrue(lines.get(5), lines.get(5).startsWith("start run=1 "));
        assertTrue(lines.get(6), lines.get(6).startsWith("stop run=1 "));
        assertFalse(lines.get(6), lines.get(6).contains("failed"));
        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        assertEquals(0, t.faults);
    }

    @Test public void aFailedWriterStoppedTwiceLogsOneFailedStopLine() throws Exception {
        File notAFolder = tmp.newFile("blocker");
        Harness h = new Harness(new File(notAFolder, "tracer"));
        IterativeOpModeTraceTest.ShooterTeleOp op = runAndStopTwice(h);
        assertTrue(h.session.run().writer.awaitDone(5000));
        Thread.sleep(3 * TraceWriter.TICK_MS);

        List<String> lines = logcat();
        assertEquals(2, lines.size());
        assertTrue(lines.get(0), lines.get(0).startsWith("writer failed run=? opmode=Test OpMode"));
        assertEquals("stop run=? file=? failed=true opmode=Test OpMode", lines.get(1));
        assertFalse(op.telemetry instanceof TracingTelemetry);
        assertFalse(op.hardwareMap instanceof TracingHardwareMap);
    }
}
