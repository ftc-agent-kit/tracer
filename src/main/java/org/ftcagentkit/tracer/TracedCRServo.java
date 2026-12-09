package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.CRServoImplEx;
import com.qualcomm.robotcore.hardware.ServoControllerEx;

import java.util.ArrayList;
import java.util.List;

/** A second {@link CRServoImplEx} on the same controller and port as the configured one. */
final class TracedCRServo extends CRServoImplEx implements TracedDevice {
    private static final List<String> METHODS = new ArrayList<>();
    private static final int SET_POWER = DeviceNames.slot(METHODS, "setPower");
    private static final int SET_DIRECTION = DeviceNames.slot(METHODS, "setDirection");
    private static final int PWM_ENABLED = DeviceNames.slot(METHODS, "pwmEnabled");
    private static final int SET_PULSE_WIDTH = DeviceNames.slot(METHODS, "setPulseWidth");

    private final DeviceNames names;

    TracedCRServo(CRServoImplEx real, String name) {
        super(SilentController.of(ServoControllerEx.class), real.getPortNumber(), real.getDirection(), null);
        this.controller = real.getController();
        this.controllerEx = (ServoControllerEx) real.getController();
        this.names = new DeviceNames(name, METHODS);
    }

    @Override public DeviceNames names() {
        return names;
    }

    /** {@code CRServoImpl.resetDeviceConfigurationForOpMode} sets only this object's fields, in SDK 11.0 to 12.0. */
    @Override public void resetForOpMode() {
        super.resetDeviceConfigurationForOpMode();
    }

    @Override public void setPower(double power) {
        super.setPower(power);
        names.num(SET_POWER, power);
    }

    @Override public void setDirection(Direction direction) {
        super.setDirection(direction);
        names.text(SET_DIRECTION, TracedMotor.nameOf(direction));
    }

    /** SDK 12's {@code CRServoImplEx.setPulseWidth}; see {@link TracedServo#setPulseWidth}. */
    public void setPulseWidth(double microseconds) {
        TracedServo.sendPulseWidth(controllerEx, getPortNumber(), microseconds);
        names.num(SET_PULSE_WIDTH, microseconds);
    }

    @Override public void setPwmEnable() {
        super.setPwmEnable();
        names.bool(PWM_ENABLED, true);
    }

    @Override public void setPwmDisable() {
        super.setPwmDisable();
        names.bool(PWM_ENABLED, false);
    }
}
