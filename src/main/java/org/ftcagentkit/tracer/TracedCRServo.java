package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.CRServoImplEx;
import com.qualcomm.robotcore.hardware.ServoControllerEx;

/** A second {@link CRServoImplEx} on the same controller and port as the configured one. */
final class TracedCRServo extends CRServoImplEx {
    private final Recorder rec;
    private final int setPower;
    private final int setDirection;
    private final int pwmEnabled;

    TracedCRServo(CRServoImplEx real, String name, Recorder rec) {
        super(SilentController.of(ServoControllerEx.class), real.getPortNumber(), real.getDirection(), null);
        this.controller = real.getController();
        this.controllerEx = (ServoControllerEx) real.getController();
        this.rec = rec;
        String p = Recorder.DEVICE + name + ".";
        setPower = rec.fixedName(p + "setPower");
        setDirection = rec.fixedName(p + "setDirection");
        pwmEnabled = rec.fixedName(p + "pwmEnabled");
    }

    @Override public void setPower(double power) {
        super.setPower(power);
        rec.num(setPower, power);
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
