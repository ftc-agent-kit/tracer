package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorImplEx;
import com.qualcomm.robotcore.hardware.HardwareDevice;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.qualcomm.robotcore.hardware.Servo;
import com.qualcomm.robotcore.hardware.ServoImplEx;
import com.qualcomm.robotcore.hardware.VoltageSensor;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/** Lookups through the tracing map return the same driver object as the configured map. */
public class TracingHardwareMapTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    static VoltageSensor driver(String label) {
        return (VoltageSensor) Proxy.newProxyInstance(VoltageSensor.class.getClassLoader(),
                new Class<?>[] {VoltageSensor.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hashCode": return System.identityHashCode(proxy);
                        case "equals": return proxy == args[0];
                        case "toString":
                        case "getDeviceName":
                        case "getConnectionInfo": return label;
                        case "getManufacturer": return HardwareDevice.Manufacturer.Other;
                        case "getVersion": return 1;
                        case "getVoltage": return 12.0;
                        default: return null;
                    }
                });
    }

    /**
     * One config entry with two drivers, as {@code HardwareFactory.addUserDevicesToMap} builds it:
     * both under the name in order, and each typed mapping holding the first driver that fits.
     * The configured map's device set iterates in hash order, so repeat to cover both orders.
     */
    @Test public void twoDriversUnderOneNameResolveAsInTheConfiguredMap() throws Exception {
        for (int trial = 0; trial < 200; trial++) {
            HardwareMap configured = new HardwareMap(null, null);
            VoltageSensor first = driver("first");
            VoltageSensor second = driver("second");
            configured.put("sensor", Arrays.<HardwareDevice>asList(first, second));
            configured.voltageSensor.putLocal("sensor", first);
            TracingHardwareMap tracing = new TracingHardwareMap(configured, new Recorder(64, 64), LogSink.LOGCAT);

            assertSame(configured.get("sensor"), tracing.get("sensor"));
            assertSame(first, tracing.get("sensor"));
            assertSame(first, tracing.get(HardwareDevice.class, "sensor"));
            assertSame(first, tracing.get(VoltageSensor.class, "sensor"));
            assertSame(first, tracing.tryGet(VoltageSensor.class, "sensor"));
            assertSame(first, tracing.voltageSensor.get("sensor"));
        }
    }

    /** A device whose hash changes after it is configured has no names in the configured map's reverse lookup. */
    @Test public void aDeviceTheConfiguredMapCannotNameStillLetsTheRunBeTraced() throws Exception {
        android.util.Log.clearTracerLines();
        Harness h = new Harness(tmp.newFolder());
        int[] hash = {1};
        VoltageSensor odd = (VoltageSensor) Proxy.newProxyInstance(VoltageSensor.class.getClassLoader(),
                new Class<?>[] {VoltageSensor.class}, (proxy, method, args) -> {
                    switch (method.getName()) {
                        case "hashCode": return hash[0];
                        case "equals": return proxy == args[0];
                        case "toString": return "odd";
                        case "getVoltage": return 12.0;
                        default: return null;
                    }
                });
        h.configured.voltageSensor.put("battery", odd);
        hash[0] = 2;
        assertTrue(h.configured.getNamesOf(odd).isEmpty());

        IterativeOpModeTraceTest.ShooterTeleOp op = new IterativeOpModeTraceTest.ShooterTeleOp();
        h.init(op);
        assertTrue("the run is traced", op.hardwareMap instanceof TracingHardwareMap);
        assertSame(odd, op.hardwareMap.get("battery"));
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 5);
        h.stop(op);
        TraceFile t = h.trace();

        assertEquals(Arrays.asList("init", "start", "stop"), t.values("run:lifecycle"));
        List<String> names = new ArrayList<>();
        for (String[] d : t.devices) names.add(d[0]);
        assertTrue(names.toString(), names.contains("battery"));
        String first = android.util.Log.tracerLines().get(0);
        assertTrue(first, first.startsWith("init run=1 "));
    }

    /** One name for a motor and a servo: each typed lookup gets its own copy, and copying sends the hub no command. */
    @Test public void aMotorAndAServoUnderOneNameEachResolveToTheirCopy() throws Exception {
        FakeHub hub = new FakeHub();
        HardwareMap configured = hub.configuredMap();
        hub.read("getMotorType", 2, FakeHub.motorType());
        DcMotorImplEx motor = new DcMotorImplEx(hub.motors, 2, DcMotor.Direction.FORWARD, FakeHub.motorType());
        ServoImplEx servo = new ServoImplEx(hub.servos, 2, null);
        configured.dcMotor.put("arm", motor);
        configured.servo.put("arm", servo);
        hub.clearCalls();
        TracingHardwareMap tracing = new TracingHardwareMap(configured, new Recorder(64, 64), LogSink.LOGCAT);

        // Copying a motor reads its type; LynxDcMotorController.getMotorType returns a cached field.
        List<String> sent = new ArrayList<>(hub.calls());
        sent.removeIf(c -> c.startsWith("DcMotorControllerEx.getMotorType"));
        assertEquals("copying sent the hub nothing", new ArrayList<String>(), sent);
        assertSame(motor, configured.get("arm"));
        assertTrue(tracing.get("arm") instanceof TracedMotor);
        assertTrue(tracing.get(DcMotor.class, "arm") instanceof TracedMotor);
        assertSame(tracing.get(DcMotor.class, "arm"), tracing.dcMotor.get("arm"));
        assertTrue(tracing.get(Servo.class, "arm") instanceof TracedServo);
        assertSame(tracing.get(Servo.class, "arm"), tracing.servo.get("arm"));
        assertSame(tracing.get(Servo.class, "arm"), tracing.tryGet(Servo.class, "arm"));
        // getAll comes from a HashSet of devices in the SDK, so only the set is comparable, not the order.
        Set<Integer> ports = new TreeSet<>();
        for (DcMotor m : configured.getAll(DcMotor.class)) ports.add(m.getPortNumber());
        Set<Integer> tracedPorts = new TreeSet<>();
        for (DcMotor m : tracing.getAll(DcMotor.class)) tracedPorts.add(m.getPortNumber());
        assertEquals(ports, tracedPorts);
    }
}
