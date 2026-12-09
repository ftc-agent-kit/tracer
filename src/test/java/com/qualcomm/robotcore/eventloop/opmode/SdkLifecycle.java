package com.qualcomm.robotcore.eventloop.opmode;

import com.qualcomm.robotcore.hardware.Gamepad;
import com.qualcomm.robotcore.hardware.HardwareMap;

import org.firstinspires.ftc.robotcore.internal.opmode.OpModeServices;

/**
 * Opens the SDK's package-private OpMode hooks to the tests, which call them in the order
 * {@code OpModeManagerImpl.runActiveOpMode} does in SDK 12.0.0. The OpMode thread, telemetry and
 * gamepad copying are the SDK's own code.
 */
public final class SdkLifecycle {
    private SdkLifecycle() {
    }

    /** What the manager sets before it calls the listeners' onOpModePreInit. */
    public static void prepare(OpMode opMode, HardwareMap hardwareMap, OpModeServices services,
                               Gamepad latest1, Gamepad latest2) {
        opMode.gamepad1 = new Gamepad();
        opMode.gamepad2 = new Gamepad();
        opMode.hardwareMap = hardwareMap;
        opMode.internalOpModeServices = services;
        opMode.newGamepadDataAvailable(latest1, latest2);
        opMode.resetRuntime();
    }

    /**
     * What {@code runActiveOpMode} does after the swap and before {@code callActiveOpModeInit}:
     * every OpMode but the default one gets the manager's devices reset, by the SDK's own
     * {@code resetHardwareForOpMode}. {@code SdkFactsTest} pins that order in the bytecode.
     */
    public static void resetHardware(OpMode opMode, HardwareMap managerMap) {
        if (opMode instanceof OpModeManagerImpl.DefaultOpMode) return;
        OpModeManagerImpl manager = managerWithoutAndroid();
        manager.hardwareMap = managerMap;
        manager.resetHardwareForOpMode();
    }

    /** The manager's constructor needs an Activity; resetHardwareForOpMode reads only hardwareMap. */
    private static OpModeManagerImpl managerWithoutAndroid() {
        try {
            java.lang.reflect.Field f = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe");
            f.setAccessible(true);
            Object unsafe = f.get(null);
            return (OpModeManagerImpl) unsafe.getClass().getMethod("allocateInstance", Class.class)
                    .invoke(unsafe, OpModeManagerImpl.class);
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(e);
        }
    }

    public static void init(OpMode opMode) {
        opMode.internalInit();
    }

    public static void start(OpMode opMode) {
        opMode.internalStart();
    }

    /** Requests stop and waits for the OpMode thread, as the manager does. */
    public static void stop(OpMode opMode) {
        opMode.internalStop();
        opMode.internalThrowOpModeExceptionIfPresent();
    }

    /** Stops the OpMode without rethrowing, as {@code callActiveOpModeStop} does after a user-code exception. */
    public static void requestStop(OpMode opMode) {
        opMode.internalStop();
    }

    /** Throws what the OpMode thread caught, the way the manager surfaces it on the event loop. */
    public static void throwIfFailed(OpMode opMode) {
        opMode.internalThrowOpModeExceptionIfPresent();
    }

    public static void eventLoopIteration(OpMode opMode) {
        opMode.internalOnEventLoopIteration();
    }
}
