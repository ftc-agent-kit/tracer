package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.DcMotor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/** A telemetry value is recorded as it was when addData was called, turned into text on the team's thread. */
public class TelemetryValueTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static final class Pose {
        volatile int x;
        final Set<String> toStringThreads = ConcurrentHashMap.newKeySet();

        @Override public String toString() {
            toStringThreads.add(Thread.currentThread().getName());
            return "x=" + x;
        }
    }

    /** Updates one pose object every loop and shows it as an object and through a format. */
    static final class PoseTeleOp extends OpMode {
        final Pose pose = new Pose();
        final AtomicInteger loops = new AtomicInteger();

        @Override public void init() {
            telemetry.setMsTransmissionInterval(0);
        }

        @Override public void loop() {
            pose.x = loops.get();
            telemetry.addData("poseObject", pose);
            telemetry.addData("poseFormat", "%s", pose);
            telemetry.update();
            loops.incrementAndGet();
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }

        @Override public void stop() {
            pose.x = -999;
        }
    }

    @Test public void aMutableObjectIsRecordedAsItWasAtEachCall() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        PoseTeleOp op = new PoseTeleOp();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 200);
        h.stop(op);
        int loops = op.loops.get();
        TraceFile t = h.trace();

        List<String> eachLoop = new ArrayList<>();
        for (int i = 0; i < loops; i++) eachLoop.add("x=" + i);
        assertEquals(eachLoop, t.values("tel:poseObject"));
        assertEquals(eachLoop, t.values("tel:poseFormat"));
        assertFalse("team toString ran on the Tracer's thread: " + op.pose.toStringThreads,
                op.pose.toStringThreads.contains("Tracer-writer"));
    }

    @Test public void noTextIsMadeOnceTheRecorderStopsAccepting() {
        Recorder rec = new Recorder(64, 64);
        Pose pose = new Pose();
        rec.stopAccepting();
        rec.telemetry("pose", pose);
        rec.telemetryFormat("poseFormat", "%s", new Object[] {pose});

        assertTrue("toString ran on " + pose.toStringThreads, pose.toStringThreads.isEmpty());
    }

    @Test public void valuesThatCannotChangeAreRecordedWithoutAllocating() {
        com.sun.management.ThreadMXBean mx = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        Recorder rec = new Recorder(1 << 16, 64);
        Object[] immutable = {1.5, 2f, 3, 4L, (short) 5, (byte) 6, true, 'c', "text", null, DcMotor.RunMode.RUN_USING_ENCODER};
        for (Object v : immutable) rec.telemetry("caption", v);
        for (int i = 0; i < 20_000; i++) rec.telemetry("caption", immutable[i % immutable.length]);

        int calls = 10_000;
        long before = mx.getCurrentThreadAllocatedBytes();
        for (int i = 0; i < calls; i++) rec.telemetry("caption", immutable[i % immutable.length]);
        long bytes = mx.getCurrentThreadAllocatedBytes() - before;

        assertTrue("an addData call with a value that cannot change allocated " + bytes + " bytes over " + calls
                + " calls", bytes < calls);
    }
}
