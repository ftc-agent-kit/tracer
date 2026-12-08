package com.qualcomm.robotcore.util;

/**
 * Desktop stand-in for the SDK's Device, whose static init needs a running Android app context.
 * HardwareMap.tryGet asks it one question on every call.
 */
public final class Device {
    private Device() {
    }

    public static boolean isRevControlHub() {
        return false;
    }
}
