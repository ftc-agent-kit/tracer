package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.hardware.HardwareMap;

import org.firstinspires.ftc.ftccommon.internal.manualcontrol.ManualControlOpMode;
import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The mode file in the Trace folder decides, at each init, how much of the run is recorded. */
public class ModeTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    private static List<String> logcat() {
        List<String> out = new ArrayList<>();
        for (String l : android.util.Log.tracerLines()) out.add(l.split("\n")[0]);
        return out;
    }

    private static void writeModeFile(File dir, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(TracerMode.file(dir))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    private static long motorPowerCalls(Harness h) {
        return h.hub.calls().stream().filter(c -> c.contains("setMotorPower")).count();
    }

    private static File[] traces(File dir) {
        File[] files = dir.listFiles((d, n) -> TraceFiles.TRACE_NAME.matcher(n).matches());
        return files == null ? new File[0] : files;
    }

    @Test public void withNoModeFileEveryRunIsTracedInFull() throws Exception {
        File dir = tmp.newFolder();
        assertSame(TracerMode.FULL, TracerMode.read(dir, LogSink.LOGCAT));
        assertTrue("a missing file is not a warning", logcat().isEmpty());
    }

    @Test public void theModeFileIsReadInAnyCaseAndSpacing() throws Exception {
        File dir = tmp.newFolder();
        writeModeFile(dir, "  log_only \r\n");
        assertSame(TracerMode.LOG_ONLY, TracerMode.read(dir, LogSink.LOGCAT));
        writeModeFile(dir, "Off");
        assertSame(TracerMode.OFF, TracerMode.read(dir, LogSink.LOGCAT));
    }

    @Test public void aModeFileThatNamesNoModeMeansFullAndSaysSo() throws Exception {
        File dir = tmp.newFolder();
        writeModeFile(dir, "quiet");
        assertSame(TracerMode.FULL, TracerMode.read(dir, LogSink.LOGCAT));
        assertEquals(Arrays.asList("mode file " + TracerMode.file(dir).getPath() + " says \"quiet\"; using mode FULL"),
                logcat());
    }

    @Test public void aSavedModeIsReadBack() throws Exception {
        File dir = new File(tmp.getRoot(), "not/yet/made");
        for (TracerMode m : TracerMode.values()) {
            m.save(dir);
            assertSame(m, TracerMode.read(dir, LogSink.LOGCAT));
        }
    }

    @Test public void logOnlyRecordsTheTeamsCallsButLeavesHardwareMapAndTelemetryAlone() throws Exception {
        File dir = tmp.newFolder();
        TracerMode.LOG_ONLY.save(dir);
        Harness h = new Harness(dir);
        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        HardwareMap mapDuringRun = op.hardwareMap;
        Telemetry telemetryDuringRun = op.telemetry;
        h.start(op);
        h.latest1.a = true;
        Harness.await(op, () -> op.loops.get() >= 30);
        Thread.sleep(100);
        h.stop(op);
        TraceFile t = h.trace();

        assertSame(h.configured, mapDuringRun);
        assertFalse(telemetryDuringRun instanceof TracingTelemetry);
        assertTrue("the OpMode still drove the motor", motorPowerCalls(h) > 0);
        assertFalse("the Driver Station still got telemetry", h.sent().isEmpty());

        assertEquals("LOG_ONLY", t.headerValue("#mode"));
        assertTrue("no device lines without the hardware map copy", t.devices.isEmpty());
        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        assertEquals(Arrays.asList("spinup", "fire"), t.values("log:phase"));
        assertEquals(Arrays.asList("true"), t.values("pad1:a"));
        assertTrue(t.entries.stream().noneMatch(e -> e.name.startsWith("dev:") || e.name.startsWith("tel:")));
        assertEquals(Arrays.asList("#loop", "none", "0"), Arrays.asList(t.loop));
        assertTrue(t.end != null);
    }

    @Test public void offWritesNoTraceAndStillEndsTheRunWithOneStopLineAfterStop() throws Exception {
        File dir = tmp.newFolder();
        TracerMode.OFF.save(dir);
        Harness h = new Harness(dir);
        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        assertSame(h.configured, op.hardwareMap);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 10);
        List<String> beforeStop = logcat();
        h.stopTwice(op);

        assertEquals(Arrays.asList("off opmode=Test OpMode"), beforeStop);
        assertEquals(Arrays.asList("off opmode=Test OpMode", "stop run=? file=? off=true opmode=Test OpMode"), logcat());
        assertEquals(0, traces(dir).length);
        assertNull(h.session.run());
        assertTrue("the OpMode still drove the motor", motorPowerCalls(h) > 0);
    }

    @Test public void aModeChangeTakesEffectAtTheNextInit() throws Exception {
        File dir = tmp.newFolder();
        TracerMode.OFF.save(dir);
        Harness h = new Harness(dir);
        RunNumberTest.Idle first = new RunNumberTest.Idle();
        h.init(first);
        TracerMode.FULL.save(dir);
        h.stop(first);
        RunNumberTest.Idle second = new RunNumberTest.Idle();
        h.init(second);
        h.stop(second);
        TraceFile t = h.trace();

        assertEquals("FULL", t.headerValue("#mode"));
        assertEquals("1", t.headerValue("#run"));
        assertEquals(1, traces(dir).length);
    }

    @Test public void manualControlFromTheRevHardwareClientIsNotTraced() throws Exception {
        File dir = tmp.newFolder();
        Harness h = new Harness(dir);
        ManualControlOpMode manual = new ManualControlOpMode();
        h.session.onOpModePreInit(manual);
        h.session.onOpModePostStop(manual);

        assertNull(h.session.run());
        assertTrue(logcat().isEmpty());
        assertEquals(0, traces(dir).length);
    }
}
