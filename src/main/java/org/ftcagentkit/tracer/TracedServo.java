package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.ServoImplEx;
import com.qualcomm.robotcore.hardware.ServoControllerEx;

import java.util.ArrayList;
import java.util.List;

/** A second {@link ServoImplEx} on the same controller and port as the configured one. */
final class TracedServo extends ServoImplEx implements TracedDevice {
    private static final List<String> METHODS = new ArrayList<>();
    private static final int SET_POSITION = DeviceNames.slot(METHODS, "setPosition");
    private static final int SET_DIRECTION = DeviceNames.slot(METHODS, "setDirection");
    private static final int PWM_ENABLED = DeviceNames.slot(METHODS, "pwmEnabled");

    private final DeviceNames names;

    TracedServo(ServoImplEx real, String name) {
        super(SilentController.of(ServoControllerEx.class), real.getPortNumber(), real.getDirection(), null);
        this.controller = real.getController();
        this.controllerEx = (ServoControllerEx) real.getController();
        this.names = new DeviceNames(name, METHODS);
    }

    @Override public DeviceNames names() {
        return names;
    }

    /** {@code ServoImpl.resetDeviceConfigurationForOpMode} sets only this object's fields, in SDK 11.0 to 12.0. */
    @Override public void resetForOpMode() {
        super.resetDeviceConfigurationForOpMode();
    }

    @Override public void setPosition(double position) {
        super.setPosition(position);
        names.num(SET_POSITION, position);
    }

    @Override public void setDirection(Direction direction) {
        super.setDirection(direction);
        names.text(SET_DIRECTION, TracedMotor.nameOf(direction));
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
