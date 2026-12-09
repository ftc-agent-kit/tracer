package org.ftcagentkit.tracer;

/** A motor, servo or CR servo copy that records what the OpMode asks of it. */
interface TracedDevice {
    DeviceNames names();

    /**
     * Puts the copy's own state back as the SDK's {@code resetDeviceConfigurationForOpMode} puts
     * the original's before each OpMode's init, without telling the controller a second time.
     */
    void resetForOpMode();
}
