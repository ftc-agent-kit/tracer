package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.hardware.DcMotor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** A LinearOpMode is timed only by Tracer.loopStart(); everything else is recorded as for OpMode. */
public class LinearOpModeTraceTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static final class Auto extends LinearOpMode {
        final boolean markLoops;
        final AtomicInteger loops = new AtomicInteger();

        Auto(boolean markLoops) {
            this.markLoops = markLoops;
        }

        @Override public void runOpMode() {
            DcMotor intake = hardwareMap.get(DcMotor.class, "intake");
            while (opModeInInit()) {
                if (markLoops) Tracer.loopStart();
                telemetry.addData("status", "ready");
                telemetry.update();
                sleep(5);
            }
            waitForStart();
            while (opModeIsActive()) {
                if (markLoops) Tracer.loopStart();
                intake.setPower(1);
                telemetry.addData("status", "running");
                telemetry.update();
                loops.incrementAndGet();
                sleep(5);
            }
            intake.setPower(0);
        }
    }

    private TraceFile run(Auto op) throws Exception {
        Harness h = new Harness(tmp.newFolder());
        h.init(op);
        Thread.sleep(50);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 30);
        h.stop(op);
        return h.trace();
    }

    @Test public void loopStartTimesEachIteration() throws Exception {
        Auto op = new Auto(true);
        TraceFile t = run(op);

        assertEquals("LinearOpMode", t.headerValue("#opmodeKind"));
        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        assertEquals(Arrays.asList("ready", "running"), t.values("tel:status"));
        assertEquals(Arrays.asList("1", "0"), t.values("dev:intake.setPower"));

        assertEquals("loopStart", t.loop[1]);
        long samples = Long.parseLong(t.loop[2]);
        int loops = op.loops.get();
        assertTrue("one sample per marked loop after start: " + samples + " of " + loops,
                samples >= loops - 2 && samples <= loops);
        double mean = Double.parseDouble(t.loop[3]);
        double min = Double.parseDouble(t.loop[4]);
        assertTrue("each loop sleeps 5 ms: min " + min, min >= 5.0);
        assertTrue("mean " + mean, mean >= min);
        for (TraceFile.Entry e : t.entries("run:loopMs")) {
            assertTrue("loop time only after start", e.ms > t.entries("run:lifecycle").get(1).ms);
        }
    }

    @Test public void withoutLoopStartTheTraceSaysSo() throws Exception {
        TraceFile t = run(new Auto(false));

        assertEquals(Arrays.asList("#loop", "none", "0"), Arrays.asList(t.loop));
        assertTrue(t.entries("run:loopMs").isEmpty());
        assertEquals(Arrays.asList("ready", "running"), t.values("tel:status"));
    }
}
