package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.ServoControllerEx;
import com.qualcomm.robotcore.hardware.ServoImplEx;

/** A second {@link ServoImplEx} on the same controller and port as the configured one. */
final class TracedServo extends ServoImplEx {
    private final Recorder rec;
    private final int setPosition;
    private final int setDirection;
    private final int pwmEnabled;

    TracedServo(ServoImplEx real, String name, Recorder rec) {
        super(SilentController.of(ServoControllerEx.class), real.getPortNumber(), real.getDirection(), null);
        this.controller = real.getController();
        this.controllerEx = (ServoControllerEx) real.getController();
        this.rec = rec;
        String p = Recorder.DEVICE + name + ".";
        setPosition = rec.fixedName(p + "setPosition");
        setDirection = rec.fixedName(p + "setDirection");
        pwmEnabled = rec.fixedName(p + "pwmEnabled");
    }

    @Override public void setPosition(double position) {
        super.setPosition(position);
        rec.num(setPosition, position);
    }

    @Override public void setDirection(Direction direction) {
        super.setDirection(direction);
        rec.text(setDirection, TracedMotor.nameOf(direction));
    }

    @Override public void setPwmEnable() {
        super.setPwmEnable();
        rec.bool(pwmEnabled, true);
    }

    @Override public void setPwmDisable() {
        super.setPwmDisable();
        rec.bool(pwmEnabled, false);
    }
}
