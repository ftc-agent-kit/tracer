package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.CRServoImplEx;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorControllerEx;
import com.qualcomm.robotcore.hardware.DcMotorImplEx;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.qualcomm.robotcore.hardware.ServoControllerEx;
import com.qualcomm.robotcore.hardware.ServoImplEx;
import com.qualcomm.robotcore.hardware.configuration.typecontainers.MotorConfigurationType;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Stands in for one REV hub: a motor controller and a servo controller that log every call they
 * receive. Reads return values the test sets; a set followed by the matching get returns what was
 * set, as the real controllers' caches do. The hardware map holds the SDK's own device classes on
 * top of these controllers, built as the SDK's HardwareDeviceManager builds them.
 */
final class FakeHub {
    final List<String> calls = new ArrayList<>();
    /** Off for the benchmark, so the fake's own bookkeeping does not swamp the cost being measured. */
    volatile boolean logCalls = true;
    private final Map<String, Object> state = new HashMap<>();
    final DcMotorControllerEx motors = controller(DcMotorControllerEx.class);
    final ServoControllerEx servos = controller(ServoControllerEx.class);

    static MotorConfigurationType motorType() {
        return new MotorConfigurationType();
    }

    /** Sets what a controller read returns, for example {@code read("getMotorCurrentPosition", 0, 120)}. */
    synchronized void read(String method, int port, Object value) {
        state.put(method.substring(3) + ":" + port, value);
    }

    synchronized List<String> calls() {
        return new ArrayList<>(calls);
    }

    /**
     * The calls in an order two runs can share: the SDK resets devices in its map's hash order,
     * which differs from one run to the next, so the resets are sorted and kept apart.
     */
    static final class Comparable {
        final List<String> ordered = new ArrayList<>();
        final List<String> resets = new ArrayList<>();
        /** Copying a motor reads its type once; LynxDcMotorController.getMotorType returns a cached field. */
        final List<String> typeReads = new ArrayList<>();

        @Override public boolean equals(Object o) {
            return o instanceof Comparable && ordered.equals(((Comparable) o).ordered) && resets.equals(((Comparable) o).resets);
        }

        @Override public int hashCode() {
            return ordered.hashCode() * 31 + resets.hashCode();
        }

        @Override public String toString() {
            return "resets " + resets + "\nthen " + ordered;
        }
    }

    synchronized Comparable comparable() {
        Comparable c = new Comparable();
        for (String call : calls) {
            if (call.startsWith("DcMotorControllerEx.getMotorType")) c.typeReads.add(call);
            else if (call.contains("resetDeviceConfigurationForOpMode")) c.resets.add(call);
            else c.ordered.add(call);
        }
        java.util.Collections.sort(c.resets);
        java.util.Collections.sort(c.typeReads);
        return c;
    }

    synchronized void clearCalls() {
        calls.clear();
    }

    /** The configured map a Robot Controller would build: shooter, intake, gate, and a voltage-free LED. */
    HardwareMap configuredMap() {
        HardwareMap map = new HardwareMap(null, null);
        read("getMotorType", 0, motorType());
        read("getMotorType", 1, motorType());
        map.dcMotor.put("shooter", new DcMotorImplEx(motors, 0, DcMotor.Direction.FORWARD, motorType()));
        map.dcMotor.put("intake", new DcMotorImplEx(motors, 1, DcMotor.Direction.REVERSE, motorType()));
        map.servo.put("gate", new ServoImplEx(servos, 0, null));
        map.crservo.put("spinner", new CRServoImplEx(servos, 1, null));
        clearCalls();
        return map;
    }

    private <T> T controller(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(FakeHub.class.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("toString")) return type.getSimpleName();
                    if (name.equals("hashCode")) return System.identityHashCode(proxy);
                    if (name.equals("equals")) return proxy == args[0];
                    if (!logCalls) return defaultFor(method.getReturnType());
                    synchronized (FakeHub.this) {
                        calls.add(type.getSimpleName() + "." + name + (args == null ? "[]" : Arrays.deepToString(args)));
                        if (name.startsWith("set") && args != null && args.length >= 2 && args[0] instanceof Integer) {
                            state.put(name.substring(3) + ":" + args[0], args[1]);
                            return null;
                        }
                        if ((name.startsWith("get") || name.startsWith("is")) && args != null && args[0] instanceof Integer) {
                            Object v = state.get(name.substring(name.startsWith("get") ? 3 : 2) + ":" + args[0]);
                            if (v != null && method.getReturnType().isInstance(v) || v != null && method.getReturnType().isPrimitive()) return v;
                        }
                    }
                    return defaultFor(method.getReturnType());
                }));
    }

    private static Object defaultFor(Class<?> r) {
        if (r == boolean.class) return false;
        if (r == int.class) return 0;
        if (r == long.class) return 0L;
        if (r == double.class) return 0.0;
        if (r == float.class) return 0f;
        if (r == DcMotor.RunMode.class) return DcMotor.RunMode.RUN_WITHOUT_ENCODER;
        if (r == DcMotor.ZeroPowerBehavior.class) return DcMotor.ZeroPowerBehavior.BRAKE;
        return null;
    }
}
