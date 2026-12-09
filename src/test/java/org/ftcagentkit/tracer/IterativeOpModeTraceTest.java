package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.CRServo;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.Servo;

import org.firstinspires.ftc.robotcore.external.navigation.CurrentUnit;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** One iterative OpMode run, end to end, checked through the Trace file and the logcat lines. */
public class IterativeOpModeTraceTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    /** A TeleOp that spins a shooter up, then reports ready, calling telemetry.update() itself. */
    static final class ShooterTeleOp extends OpMode {
        final AtomicInteger loops = new AtomicInteger();
        DcMotorEx shooter;
        Servo gate;
        CRServo spinner;

        @Override public void init() {
            shooter = hardwareMap.get(DcMotorEx.class, "shooter");
            gate = hardwareMap.get(Servo.class, "gate");
            spinner = hardwareMap.crservo.get("spinner");
            hardwareMap.tryGet(DcMotor.class, "climber");
            try {
                hardwareMap.get(DcMotor.class, "shooterr");
            } catch (IllegalArgumentException expected) {
                telemetry.addData("lookup", "failed");
            }
            try {
                hardwareMap.dcMotor.get("lift");
            } catch (IllegalArgumentException expected) {
                telemetry.addData("lookup", "failed twice");
            }
            shooter.setMode(DcMotor.RunMode.RUN_USING_ENCODER);
        }

        @Override public void loop() {
            boolean ready = loops.get() >= 10;
            shooter.setPower(ready ? 1.0 : 0.5);
            gate.setPosition(ready ? 0.8 : 0.2);
            spinner.setPower(-1);
            double velocity = shooter.getVelocity();
            shooter.getCurrentPosition();
            shooter.getCurrent(CurrentUnit.AMPS);
            telemetry.addData("velocity", velocity);
            telemetry.addData("state", ready ? "READY" : "SPINUP");
            telemetry.addData("ready", ready);
            telemetry.addData("power", "%.2f", ready ? 1.0 : 0.5);
            telemetry.addLine(ready ? "Shooter ready" : "Shooter spinning");
            Tracer.log("phase", ready ? "fire" : "spinup");
            Tracer.log("shots", loops.get() / 100);
            Tracer.log("ready", ready);
            telemetry.update();
            loops.incrementAndGet();
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Test public void recordsAWholeRun() throws Exception {
        Harness h = new Harness(tmp.getRoot());
        h.hub.read("getMotorVelocity", 0, 1200.0);
        h.hub.read("getMotorCurrentPosition", 0, 4321);
        h.hub.read("getMotorCurrent", 0, 2.5);
        ShooterTeleOp op = new ShooterTeleOp();

        h.init(op);
        Thread.sleep(50);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 40);
        h.hub.read("getMotorVelocity", 0, 1500.0);
        h.latest1.a = true;
        h.latest1.left_stick_y = -0.5f;
        Thread.sleep(1300);
        h.stop(op);
        int loops = op.loops.get();
        TraceFile t = h.trace();

        assertEquals("2", t.headerValue("#tracer"));
        assertEquals("FULL", t.headerValue("#mode"));
        assertEquals("1", t.headerValue("#run"));
        assertEquals("Test OpMode", t.headerValue("#opmode"));
        assertEquals("OpMode", t.headerValue("#opmodeKind"));
        assertEquals(Arrays.asList("ms", "name", "value"), t.header.get("#columns"));
        assertEquals("gate,ServoImplEx,recorded|intake,DcMotorImplEx,recorded|shooter,DcMotorImplEx,recorded|spinner,CRServoImplEx,recorded",
                joinDevices(t.devices));

        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        for (int i = 1; i < t.entries.size(); i++) {
            assertTrue("entries in time order", t.entries.get(i).ms >= t.entries.get(i - 1).ms);
        }

        assertEquals(Arrays.asList("0.5", "1"), t.values("dev:shooter.setPower"));
        assertEquals(loops, t.summary.get("dev:shooter.setPower").calls);
        assertEquals(2, t.summary.get("dev:shooter.setPower").changes);
        assertEquals("1", t.summary.get("dev:shooter.setPower").last);
        assertEquals(loops, t.countedCalls("dev:shooter.setPower"));
        assertTrue("at least two seconds of counts", t.counts.containsKey(0L) && t.counts.containsKey(1L));
        assertEquals(Arrays.asList("0.2", "0.8"), t.values("dev:gate.setPosition"));
        assertEquals(Arrays.asList("-1"), t.values("dev:spinner.setPower"));
        assertEquals(Arrays.asList("RUN_USING_ENCODER"), t.values("dev:shooter.setMode"));

        assertEquals(Arrays.asList("1200", "1500"), t.values("dev:shooter.getVelocity"));
        assertEquals(Arrays.asList("4321"), t.values("dev:shooter.getCurrentPosition"));
        assertEquals(Arrays.asList("2.5"), t.values("dev:shooter.getCurrent.AMPS"));

        assertEquals(Arrays.asList("1200", "1500"), t.values("tel:velocity"));
        assertEquals(Arrays.asList("SPINUP", "READY"), t.values("tel:state"));
        assertEquals(Arrays.asList("false", "true"), t.values("tel:ready"));
        assertEquals(Arrays.asList("0.50", "1.00"), t.values("tel:power"));
        assertEquals(Arrays.asList("failed", "failed twice"), t.values("tel:lookup"));
        assertEquals(Arrays.asList("Shooter spinning", "Shooter ready"), t.values("line:1"));

        assertEquals(Arrays.asList("spinup", "fire"), t.values("log:phase"));
        assertEquals("0", t.values("log:shots").get(0));
        assertEquals(Arrays.asList("false", "true"), t.values("log:ready"));

        assertEquals(Arrays.asList("tryGet DcMotor \"climber\"", "get DcMotor \"shooterr\"", "mapping.get DcMotor \"lift\""),
                t.values("run:lookupFailed"));
        assertEquals(Long.valueOf(1), t.lookupFailed.get("get DcMotor \"shooterr\""));
        assertEquals(Long.valueOf(1), t.lookupFailed.get("tryGet DcMotor \"climber\""));
        assertEquals(Long.valueOf(1), t.lookupFailed.get("mapping.get DcMotor \"lift\""));

        assertTrue(t.values("pad1:a").contains("true"));
        assertTrue(t.values("pad1:left_stick_y").contains("-0.5"));

        assertEquals("OpMode.time", t.loop[1]);
        long samples = Long.parseLong(t.loop[2]);
        assertTrue("one sample per loop although update() runs twice: " + samples + " of " + loops,
                samples >= loops - 3 && samples <= loops);
        assertTrue("loop period includes the 2 ms sleep", Double.parseDouble(t.loop[4]) >= 2.0);
        assertEquals(samples, t.summary.get("run:loopMs").calls);

        assertEquals(0, t.dropped);
        assertEquals(0, t.faults);
        assertNotNull(t.end);
        assertEquals(t.lines.get(t.lines.size() - 1), String.join("\t", t.end));
        assertEquals(t.entries.size(), Long.parseLong(t.end[2]));

        List<String> logcat = android.util.Log.tracerLines();
        assertEquals(3, logcat.size());
        String file = t.file.getPath();
        assertEquals("init run=1 file=" + file + " mode=FULL opmode=Test OpMode", logcat.get(0));
        assertEquals("start run=1 file=" + file + " opmode=Test OpMode", logcat.get(1));
        assertTrue(logcat.get(2), logcat.get(2).matches(
                "stop run=1 file=" + java.util.regex.Pattern.quote(file)
                        + " entries=" + t.entries.size() + " bytes=" + t.file.length()
                        + " dropped=0 truncated=false syncMaxMs=\\d+ opmode=Test OpMode"));
        assertTrue(t.file.getName().matches("00001-Test_OpMode-\\d{8}-\\d{6}\\.txt"));
        assertEquals(Integer.valueOf(TraceWriter.WRITER_NICE), android.os.Process.PRIORITIES.get("Tracer-writer"));
    }

    @Test public void theFileCanBeFollowedWhileTheRunIsLive() throws Exception {
        Harness h = new Harness(tmp.getRoot());
        ShooterTeleOp op = new ShooterTeleOp();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 20);
        Thread.sleep(3 * TraceWriter.TICKS_PER_DRAIN * TraceWriter.TICK_MS);
        TraceFile live = TraceFile.read(h.session.run().writer.opened().file);
        h.stop(op);
        h.trace();

        assertEquals(Arrays.asList("init", "start"), live.values("run:lifecycle"));
        assertTrue(live.values("dev:shooter.setPower").contains("0.5"));
        assertNull(live.end);
    }

    @Test public void reusedOpModeInstanceIsWrappedOnceAndNumbersTheNextRun() throws Exception {
        Harness h = new Harness(tmp.getRoot());
        ShooterTeleOp op = new ShooterTeleOp();
        for (int run = 1; run <= 2; run++) {
            op.loops.set(0);
            h.init(op);
            h.start(op);
            Harness.await(op, () -> op.loops.get() >= 20);
            h.stop(op);
            TraceFile t = h.trace();
            assertEquals(String.valueOf(run), t.headerValue("#run"));
            assertEquals(t.summary.get("dev:shooter.setPower").calls, t.summary.get("tel:state").calls);
        }
        assertTrue(!(op.telemetry instanceof TracingTelemetry));
        assertTrue(!(op.hardwareMap instanceof TracingHardwareMap));
    }

    static String joinDevices(List<String[]> devices) {
        StringBuilder sb = new StringBuilder();
        for (String[] d : devices) {
            if (sb.length() > 0) sb.append('|');
            sb.append(String.join(",", d));
        }
        return sb.toString();
    }

    static Map<String, String> last(List<Map<String, String>> sent) {
        return sent.get(sent.size() - 1);
    }
}
