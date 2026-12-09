package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.DcMotorControllerEx;
import com.qualcomm.robotcore.hardware.DcMotorImplEx;

import org.firstinspires.ftc.robotcore.external.navigation.AngleUnit;
import org.firstinspires.ftc.robotcore.external.navigation.CurrentUnit;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * A second {@link DcMotorImplEx} on the same controller and port as the configured one. Every
 * call runs the SDK's own code; the overrides only add a record after it returns.
 */
final class TracedMotor extends DcMotorImplEx implements TracedDevice {
    private static volatile Field controllerExField;

    private static final List<String> METHODS = new ArrayList<>();
    private static final int SET_POWER = DeviceNames.slot(METHODS, "setPower");
    private static final int SET_VELOCITY = DeviceNames.slot(METHODS, "setVelocity");
    private static final int SET_VELOCITY_IN = DeviceNames.slots(METHODS, "setVelocity.", AngleUnit.values());
    private static final int SET_TARGET_POSITION = DeviceNames.slot(METHODS, "setTargetPosition");
    private static final int SET_MODE = DeviceNames.slot(METHODS, "setMode");
    private static final int SET_DIRECTION = DeviceNames.slot(METHODS, "setDirection");
    private static final int SET_ZERO_POWER_BEHAVIOR = DeviceNames.slot(METHODS, "setZeroPowerBehavior");
    private static final int MOTOR_ENABLED = DeviceNames.slot(METHODS, "motorEnabled");
    private static final int GET_VELOCITY = DeviceNames.slot(METHODS, "getVelocity");
    private static final int GET_VELOCITY_IN = DeviceNames.slots(METHODS, "getVelocity.", AngleUnit.values());
    private static final int GET_CURRENT_POSITION = DeviceNames.slot(METHODS, "getCurrentPosition");
    private static final int GET_CURRENT_IN = DeviceNames.slots(METHODS, "getCurrent.", CurrentUnit.values());

    private final DeviceNames names;

    /** Throws if the SDK's private layout differs from what this build was written against. */
    TracedMotor(DcMotorImplEx real, String name) throws ReflectiveOperationException {
        super(SilentController.of(DcMotorControllerEx.class), real.getPortNumber(), real.getDirection(), real.getMotorType());
        this.controller = real.getController();
        controllerExField().set(this, real.getController());
        super.setTargetPositionTolerance(real.getTargetPositionTolerance());
        this.names = new DeviceNames(name, METHODS);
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

    static String nameOf(Enum<?> e) {
        return e == null ? "null" : e.name();
    }

    @Override public DeviceNames names() {
        return names;
    }

    /** {@code DcMotorImpl.resetDeviceConfigurationForOpMode} also resets the port, which the SDK has done. */
    @Override public void resetForOpMode() {
        super.setDirection(Direction.FORWARD);
    }

    @Override public void setPower(double power) {
        super.setPower(power);
        names.num(SET_POWER, power);
    }

    @Override public void setVelocity(double angularRate) {
        super.setVelocity(angularRate);
        names.num(SET_VELOCITY, angularRate);
    }

    @Override public void setVelocity(double angularRate, AngleUnit unit) {
        super.setVelocity(angularRate, unit);
        if (unit != null) names.num(SET_VELOCITY_IN + unit.ordinal(), angularRate);
    }

    @Override public void setTargetPosition(int position) {
        super.setTargetPosition(position);
        names.num(SET_TARGET_POSITION, position);
    }

    @Override public void setMode(RunMode mode) {
        super.setMode(mode);
        names.text(SET_MODE, nameOf(mode));
    }

    @Override public void setDirection(Direction direction) {
        super.setDirection(direction);
        names.text(SET_DIRECTION, nameOf(direction));
    }

    @Override public void setZeroPowerBehavior(ZeroPowerBehavior zeroPowerBehavior) {
        super.setZeroPowerBehavior(zeroPowerBehavior);
        names.text(SET_ZERO_POWER_BEHAVIOR, nameOf(zeroPowerBehavior));
    }

    @Override public void setMotorEnable() {
        super.setMotorEnable();
        names.bool(MOTOR_ENABLED, true);
    }

    @Override public void setMotorDisable() {
        super.setMotorDisable();
        names.bool(MOTOR_ENABLED, false);
    }

    @Override public double getVelocity() {
        double v = super.getVelocity();
        names.num(GET_VELOCITY, v);
        return v;
    }

    @Override public double getVelocity(AngleUnit unit) {
        double v = super.getVelocity(unit);
        if (unit != null) names.num(GET_VELOCITY_IN + unit.ordinal(), v);
        return v;
    }

    @Override public int getCurrentPosition() {
        int v = super.getCurrentPosition();
        names.num(GET_CURRENT_POSITION, v);
        return v;
    }

    @Override public double getCurrent(CurrentUnit unit) {
        double v = super.getCurrent(unit);
        if (unit != null) names.num(GET_CURRENT_IN + unit.ordinal(), v);
        return v;
    }
}
