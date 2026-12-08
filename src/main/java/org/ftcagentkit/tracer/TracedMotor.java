package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.DcMotorControllerEx;
import com.qualcomm.robotcore.hardware.DcMotorImplEx;

import org.firstinspires.ftc.robotcore.external.navigation.AngleUnit;
import org.firstinspires.ftc.robotcore.external.navigation.CurrentUnit;

import java.lang.reflect.Field;

/**
 * A second {@link DcMotorImplEx} on the same controller and port as the configured one. Every
 * call runs the SDK's own code; the overrides only add a record after it returns.
 */
final class TracedMotor extends DcMotorImplEx {
    private static volatile Field controllerExField;

    private final Recorder rec;
    private final int setPower;
    private final int setVelocity;
    private final int[] setVelocityIn;
    private final int setTargetPosition;
    private final int setMode;
    private final int setDirection;
    private final int setZeroPowerBehavior;
    private final int motorEnabled;
    private final int getVelocity;
    private final int[] getVelocityIn;
    private final int getCurrentPosition;
    private final int[] getCurrentIn;

    /** Throws if the SDK's private layout differs from what this build was written against. */
    TracedMotor(DcMotorImplEx real, String name, Recorder rec) throws ReflectiveOperationException {
        super(SilentController.of(DcMotorControllerEx.class), real.getPortNumber(), real.getDirection(), real.getMotorType());
        this.controller = real.getController();
        controllerExField().set(this, real.getController());
        super.setTargetPositionTolerance(real.getTargetPositionTolerance());

        this.rec = rec;
        String p = Recorder.DEVICE + name + ".";
        setPower = rec.fixedName(p + "setPower");
        setVelocity = rec.fixedName(p + "setVelocity");
        setVelocityIn = perUnit(rec, p + "setVelocity.", AngleUnit.values());
        setTargetPosition = rec.fixedName(p + "setTargetPosition");
        setMode = rec.fixedName(p + "setMode");
        setDirection = rec.fixedName(p + "setDirection");
        setZeroPowerBehavior = rec.fixedName(p + "setZeroPowerBehavior");
        motorEnabled = rec.fixedName(p + "motorEnabled");
        getVelocity = rec.fixedName(p + "getVelocity");
        getVelocityIn = perUnit(rec, p + "getVelocity.", AngleUnit.values());
        getCurrentPosition = rec.fixedName(p + "getCurrentPosition");
        getCurrentIn = perUnit(rec, p + "getCurrent.", CurrentUnit.values());
    }

    private static Field controllerExField() throws NoSuchFieldException {
        Field f = controllerExField;
        if (f == null) {
            f = DcMotorImplEx.class.getDeclaredField("controllerEx");
            f.setAccessible(true);
            controllerExField = f;
        }
        return f;
    }

    static int[] perUnit(Recorder rec, String prefix, Enum<?>[] units) {
        int[] ids = new int[units.length];
        for (Enum<?> u : units) ids[u.ordinal()] = rec.fixedName(prefix + u.name());
        return ids;
    }

    static String nameOf(Enum<?> e) {
        return e == null ? "null" : e.name();
    }

    @Override public void setPower(double power) {
        super.setPower(power);
        rec.num(setPower, power);
    }

    @Override public void setVelocity(double angularRate) {
        super.setVelocity(angularRate);
        rec.num(setVelocity, angularRate);
    }

    @Override public void setVelocity(double angularRate, AngleUnit unit) {
        super.setVelocity(angularRate, unit);
        if (unit != null) rec.num(setVelocityIn[unit.ordinal()], angularRate);
    }

    @Override public void setTargetPosition(int position) {
        super.setTargetPosition(position);
        rec.num(setTargetPosition, position);
    }

    @Override public void setMode(RunMode mode) {
        super.setMode(mode);
        rec.text(setMode, nameOf(mode));
    }

    @Override public void setDirection(Direction direction) {
        super.setDirection(direction);
        rec.text(setDirection, nameOf(direction));
    }

    @Override public void setZeroPowerBehavior(ZeroPowerBehavior zeroPowerBehavior) {
        super.setZeroPowerBehavior(zeroPowerBehavior);
        rec.text(setZeroPowerBehavior, nameOf(zeroPowerBehavior));
    }

    @Override public void setMotorEnable() {
        super.setMotorEnable();
        rec.bool(motorEnabled, true);
    }

    @Override public void setMotorDisable() {
        super.setMotorDisable();
        rec.bool(motorEnabled, false);
    }

    @Override public double getVelocity() {
        double v = super.getVelocity();
        rec.num(getVelocity, v);
        return v;
    }

    @Override public double getVelocity(AngleUnit unit) {
        double v = super.getVelocity(unit);
        if (unit != null) rec.num(getVelocityIn[unit.ordinal()], v);
        return v;
    }

    @Override public int getCurrentPosition() {
        int v = super.getCurrentPosition();
        rec.num(getCurrentPosition, v);
        return v;
    }

    @Override public double getCurrent(CurrentUnit unit) {
        double v = super.getCurrent(unit);
        if (unit != null) rec.num(getCurrentIn[unit.ordinal()], v);
        return v;
    }
}
