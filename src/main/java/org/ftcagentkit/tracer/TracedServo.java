package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.ServoImplEx;
import com.qualcomm.robotcore.hardware.ServoControllerEx;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** A second {@link ServoImplEx} on the same controller and port as the configured one. */
final class TracedServo extends ServoImplEx implements TracedDevice {
    private static final List<String> METHODS = new ArrayList<>();
    private static final int SET_POSITION = DeviceNames.slot(METHODS, "setPosition");
    private static final int SET_DIRECTION = DeviceNames.slot(METHODS, "setDirection");
    private static final int PWM_ENABLED = DeviceNames.slot(METHODS, "pwmEnabled");
    private static final int SET_PULSE_WIDTH = DeviceNames.slot(METHODS, "setPulseWidth");
    /** {@code ServoControllerEx.setPulseWidth(int, double)}, which SDK 12 added; null on SDK 11. */
    private static final Method CONTROLLER_SET_PULSE_WIDTH = controllerSetPulseWidth();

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

    /**
     * SDK 12's {@code ServoImplEx.setPulseWidth}. SDK 11 has no such method, so this has no
     * {@code @Override} and {@code super} does not compile; it sends the one controller call the
     * SDK 12 body sends.
     */
    public void setPulseWidth(double microseconds) {
        sendPulseWidth(controllerEx, getPortNumber(), microseconds);
        names.num(SET_PULSE_WIDTH, microseconds);
    }

    static void sendPulseWidth(ServoControllerEx controller, int port, double microseconds) {
        try {
            CONTROLLER_SET_PULSE_WIDTH.invoke(controller, port, microseconds);
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof RuntimeException) throw (RuntimeException) cause;
            if (cause instanceof Error) throw (Error) cause;
            throw new IllegalStateException(cause);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Method controllerSetPulseWidth() {
        try {
            return ServoControllerEx.class.getMethod("setPulseWidth", int.class, double.class);
        } catch (NoSuchMethodException e) {
            return null;
        }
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
