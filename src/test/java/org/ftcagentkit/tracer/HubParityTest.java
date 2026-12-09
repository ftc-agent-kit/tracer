package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.CRServo;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.DcMotorSimple;
import com.qualcomm.robotcore.hardware.PIDFCoefficients;
import com.qualcomm.robotcore.hardware.Servo;
import com.qualcomm.robotcore.hardware.ServoImplEx;

import org.firstinspires.ftc.robotcore.external.navigation.AngleUnit;
import org.firstinspires.ftc.robotcore.external.navigation.CurrentUnit;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.concurrent.atomic.AtomicInteger;

/** The hub receives exactly the same calls, in the same order, with the Tracer attached. */
public class HubParityTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static final int ACTIVE_LOOPS = 30;

    /** Exercises every recorded method and some that are not recorded, then goes quiet. */
    static final class BusyOpMode extends OpMode {
        final AtomicInteger loops = new AtomicInteger();
        DcMotorEx shooter;
        DcMotor intake;
        Servo gate;
        CRServo spinner;

        @Override public void init() {
            shooter = hardwareMap.get(DcMotorEx.class, "shooter");
            intake = hardwareMap.dcMotor.get("intake");
            gate = hardwareMap.servo.get("gate");
            spinner = hardwareMap.get(CRServo.class, "spinner");
            shooter.setMode(DcMotor.RunMode.STOP_AND_RESET_ENCODER);
            shooter.setMode(DcMotor.RunMode.RUN_USING_ENCODER);
            shooter.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);
            shooter.setPIDFCoefficients(DcMotor.RunMode.RUN_USING_ENCODER, new PIDFCoefficients(10, 0, 0, 12));
            intake.setDirection(DcMotorSimple.Direction.FORWARD);
            gate.setDirection(Servo.Direction.REVERSE);
            gate.scaleRange(0.1, 0.9);
            ((ServoImplEx) gate).setPwmEnable();
        }

        @Override public void loop() {
            int n = loops.getAndIncrement();
            if (n >= ACTIVE_LOOPS) return;
            shooter.setVelocity(n * 10);
            shooter.setVelocity(n, AngleUnit.RADIANS);
            shooter.getVelocity();
            shooter.getVelocity(AngleUnit.DEGREES);
            shooter.getCurrentPosition();
            shooter.getCurrent(CurrentUnit.MILLIAMPS);
            shooter.isBusy();
            intake.setPower(n % 2 == 0 ? 0.5 : -0.5);
            intake.setTargetPosition(n * 100);
            gate.setPosition(n / 100.0);
            gate.getPosition();
            spinner.setPower(n % 3 - 1);
            spinner.setDirection(n % 2 == 0 ? DcMotorSimple.Direction.FORWARD : DcMotorSimple.Direction.REVERSE);
            if (PULSE_WIDTH != null) {
                pulseWidth(gate, 1000 + n);
                pulseWidth(spinner, 1500);
            }
            if (n == ACTIVE_LOOPS - 1) {
                ((DcMotorEx) intake).setMotorDisable();
                ((ServoImplEx) gate).setPwmDisable();
            }
        }
    }

    /** SDK 12's setPulseWidth(double) on ServoImplEx and CRServoImplEx, or null on SDK 11. */
    private static final String PULSE_WIDTH = pulseWidthOrNull();

    private static String pulseWidthOrNull() {
        try {
            ServoImplEx.class.getMethod("setPulseWidth", double.class);
            return "setPulseWidth";
        } catch (NoSuchMethodException e) {
            return null;
        }
    }

    /** Calls setPulseWidth through the device's own class, as code built against SDK 12 does. */
    private static void pulseWidth(Object device, double microseconds) {
        try {
            device.getClass().getMethod(PULSE_WIDTH, double.class).invoke(device, microseconds);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    private static FakeHub.Comparable run(Harness h) throws Exception {
        BusyOpMode op = new BusyOpMode();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() > ACTIVE_LOOPS + 5);
        h.stop(op);
        return h.hub.comparable();
    }

    @Test public void hubCallsAreIdentical() throws Exception {
        FakeHub.Comparable without = run(new Harness(tmp.newFolder(), TraceFiles.DEFAULT_RUN_LIMIT, TraceFiles.DEFAULT_TOTAL_LIMIT, false));
        Harness traced = new Harness(tmp.newFolder());
        FakeHub.Comparable with = run(traced);
        TraceFile t = traced.trace();

        assertTrue("the run made hub calls: " + without.ordered.size(), without.ordered.size() > ACTIVE_LOOPS * 10);
        assertEquals(without, with);
        assertEquals(2, with.resets.size());
        assertEquals("[]", without.typeReads.toString());
        assertEquals("[DcMotorControllerEx.getMotorType[0], DcMotorControllerEx.getMotorType[1]]", with.typeReads.toString());

        assertEquals(ACTIVE_LOOPS, t.summary.get("dev:shooter.setVelocity").calls);
        assertEquals(ACTIVE_LOOPS, t.summary.get("dev:shooter.setVelocity.RADIANS").calls);
        // The fake hub echoes the last commanded rate, as the read returned it.
        assertEquals("29", t.summary.get("dev:shooter.getVelocity").last);
        assertEquals(ACTIVE_LOOPS, t.summary.get("dev:shooter.getVelocity.DEGREES").calls);
        assertEquals(ACTIVE_LOOPS, t.summary.get("dev:shooter.getCurrent.MILLIAMPS").calls);
        assertEquals("FLOAT", t.summary.get("dev:shooter.setZeroPowerBehavior").last);
        assertEquals("2900", t.summary.get("dev:intake.setTargetPosition").last);
        assertEquals("false", t.summary.get("dev:intake.motorEnabled").last);
        assertEquals("false", t.summary.get("dev:gate.pwmEnabled").last);
        assertEquals("REVERSE", t.summary.get("dev:gate.setDirection").last);
        assertEquals(ACTIVE_LOOPS, t.summary.get("dev:spinner.setDirection").calls);
        assertEquals(ACTIVE_LOOPS, t.summary.get("dev:spinner.setDirection").changes);
        if (PULSE_WIDTH != null) {
            assertEquals(ACTIVE_LOOPS, without.ordered.stream().filter(c -> c.startsWith("ServoControllerEx.setPulseWidth[0,")).count());
            assertEquals(ACTIVE_LOOPS, t.summary.get("dev:gate.setPulseWidth").calls);
            assertEquals(ACTIVE_LOOPS, t.summary.get("dev:gate.setPulseWidth").changes);
            assertEquals(String.valueOf(1000 + ACTIVE_LOOPS - 1), t.summary.get("dev:gate.setPulseWidth").last);
            assertEquals(1, t.summary.get("dev:spinner.setPulseWidth").changes);
        }
        assertEquals(0, t.faults);
    }
}
