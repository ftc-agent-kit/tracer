package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.hardware.Servo;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * A team keeps its devices in a static field so they carry from auto to teleop. Without the
 * Tracer the SDK hands back the same objects and resets them before each init; with it, the
 * second run must behave and be recorded the same way.
 */
public class StaticHolderTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static DcMotor drive;
    static Servo claw;

    static final class Auto extends OpMode {
        final AtomicInteger loops = new AtomicInteger();

        @Override public void init() {
            drive = hardwareMap.get(DcMotor.class, "shooter");
            claw = hardwareMap.get(Servo.class, "gate");
            drive.setDirection(DcMotorSimple.Direction.REVERSE);
            claw.setDirection(Servo.Direction.REVERSE);
            claw.scaleRange(0.2, 0.8);
        }

        @Override public void loop() {
            if (loops.getAndIncrement() < 3) drive.setPower(0.3);
        }
    }

    static final class TeleOp extends OpMode {
        final AtomicInteger loops = new AtomicInteger();
        DcMotorSimple.Direction driveAtInit;
        Servo.Direction clawAtInit;
        boolean sameDrive;

        @Override public void init() {
            driveAtInit = drive.getDirection();
            clawAtInit = claw.getDirection();
            sameDrive = drive == hardwareMap.get(DcMotor.class, "shooter");
        }

        @Override public void loop() {
            int n = loops.getAndIncrement();
            if (n < 5) {
                drive.setPower(0.5);
                claw.setPosition(1);
            }
        }
    }

    private static final class Outcome {
        final List<String> hubCalls = new ArrayList<>();
        /** The SDK resets devices in its map's hash order, which differs from one map to the next. */
        final List<String> resets = new ArrayList<>();
        TeleOp teleOp;
        TraceFile teleOpTrace;
    }

    private Outcome autoThenTeleOp(boolean traced) throws Exception {
        Harness h = new Harness(tmp.newFolder(), TraceFiles.DEFAULT_RUN_LIMIT, TraceFiles.DEFAULT_TOTAL_LIMIT, traced);
        Auto auto = new Auto();
        h.init(auto);
        h.start(auto);
        Harness.await(auto, () -> auto.loops.get() > 5);
        h.stop(auto);

        Outcome o = new Outcome();
        o.teleOp = new TeleOp();
        h.init(o.teleOp);
        h.start(o.teleOp);
        Harness.await(o.teleOp, () -> o.teleOp.loops.get() > 8);
        h.stop(o.teleOp);
        for (String call : h.hub.calls()) {
            // Copying a motor reads its type once; LynxDcMotorController.getMotorType returns a cached field.
            if (call.startsWith("DcMotorControllerEx.getMotorType")) continue;
            if (call.contains("resetDeviceConfigurationForOpMode")) o.resets.add(call);
            else o.hubCalls.add(call);
        }
        java.util.Collections.sort(o.resets);
        if (traced) o.teleOpTrace = h.trace();
        return o;
    }

    @Test public void aStaticDeviceBehavesAsWithoutTheTracer() throws Exception {
        Outcome without = autoThenTeleOp(false);
        Outcome with = autoThenTeleOp(true);

        assertEquals(DcMotorSimple.Direction.FORWARD, without.teleOp.driveAtInit);
        assertEquals(without.teleOp.driveAtInit, with.teleOp.driveAtInit);
        assertEquals(without.teleOp.clawAtInit, with.teleOp.clawAtInit);
        assertEquals(without.teleOp.sameDrive, with.teleOp.sameDrive);
        // The servo's scale range and direction reset too: unreset, setPosition(1) would reach the hub as 0.2.
        assertEquals(without.hubCalls, with.hubCalls);
        assertEquals(without.resets, with.resets);
        assertEquals(4, with.resets.size());
    }

    @Test public void theSecondRunRecordsAStaticDevice() throws Exception {
        TraceFile t = autoThenTeleOp(true).teleOpTrace;
        assertEquals(5, t.summary.get("dev:shooter.setPower").calls);
        assertEquals("0.5", t.summary.get("dev:shooter.setPower").last);
        assertEquals(5, t.summary.get("dev:gate.setPosition").calls);
        assertEquals(0, t.faults);
    }
}
