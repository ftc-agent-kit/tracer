package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.hardware.CRServoImpl;
import com.qualcomm.robotcore.hardware.CRServoImplEx;
import com.qualcomm.robotcore.hardware.DcMotorImpl;
import com.qualcomm.robotcore.hardware.DcMotorImplEx;
import com.qualcomm.robotcore.hardware.HardwareMap.DeviceMapping;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.qualcomm.robotcore.hardware.ServoImpl;
import com.qualcomm.robotcore.hardware.ServoImplEx;

import org.junit.Assume;
import org.junit.Test;

import java.io.File;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;
import java.util.spi.ToolProvider;

/**
 * Facts about the FTC SDK that the Tracer depends on but no compiler checks, read from the SDK the
 * build compiled against. A future SDK that changes one fails here, before a run on a robot.
 */
public class SdkFactsTest {
    /** The invoke, field-write and instanceof targets of one method, in bytecode order. */
    private static List<String> body(Class<?> owner, String method) {
        ToolProvider javap = ToolProvider.findFirst("javap").orElseThrow(AssertionError::new);
        StringWriter out = new StringWriter();
        String classpath = new File(owner.getProtectionDomain().getCodeSource().getLocation().getPath()).getPath();
        int status = javap.run(new PrintWriter(out), new PrintWriter(out), "-c", "-p", "-cp", classpath, owner.getName());
        assertEquals(out.toString(), 0, status);
        List<String> found = new ArrayList<>();
        boolean in = false;
        for (String line : out.toString().split("\n")) {
            if (line.startsWith("  ") && !line.startsWith("   ") && line.contains(" " + method + "(")) {
                in = true;
            } else if (in && line.isEmpty()) {
                break;
            } else if (in && (line.contains("invoke") || line.contains("putfield") || line.contains("instanceof"))) {
                found.add(line.substring(line.indexOf("// ") + 3)
                        .replaceFirst("^(Method|InterfaceMethod|Field|class) ", "")
                        .replace("com/qualcomm/robotcore/", ""));
            }
        }
        assertTrue(owner.getName() + " has no method " + method, in);
        return found;
    }

    private static int indexOf(List<String> body, String needle) {
        for (int i = 0; i < body.size(); i++) {
            if (body.get(i).contains(needle)) return i;
        }
        throw new AssertionError("no " + needle + " in " + body);
    }

    @Test public void theManagerResetsDevicesBeforeTheListenersPreInit() {
        // Session.onOpModePreInit resets the copies after the SDK reset the originals, so they match.
        List<String> run = body(OpModeManagerImpl.class, "runActiveOpMode");
        int map = indexOf(run, "OpModeInternal.hardwareMap");
        int isDefault = indexOf(run, "OpModeManagerImpl$DefaultOpMode");
        int reset = indexOf(run, "resetHardwareForOpMode");
        int init = indexOf(run, "callActiveOpModeInit");
        assertTrue(run.toString(), map < isDefault && isDefault < reset && reset < init);

        List<String> callInit = body(OpModeManagerImpl.class, "callActiveOpModeInit");
        int preInit = indexOf(callInit, "onOpModePreInit");
        assertTrue(callInit.toString(), preInit < indexOf(callInit, "internalInit"));
    }

    @Test public void theManagerResetsOnlyTheDevicesInItsOwnMap() {
        // The copies are not in that map, so TracedDevice.resetForOpMode must repeat the reset.
        List<String> reset = body(OpModeManagerImpl.class, "resetHardwareForOpMode");
        assertEquals(reset.toString(), 2, reset.stream().filter(c -> c.contains("resetDeviceConfigurationForOpMode")).count());
        assertTrue(reset.toString(), reset.stream().filter(c -> c.contains("HardwareMap.")).allMatch(c ->
                c.contains("HardwareMap.getAll") || c.contains("HardwareMap.unsafeIterable")));
    }

    @Test public void eachDeviceResetIsTheOneTheCopiesRepeat() {
        // TracedMotor.resetForOpMode calls super.setDirection(FORWARD): the controller's port reset
        // already ran for the original on the same port.
        assertEquals(Arrays.asList("setDirection:(Lhardware/DcMotorSimple$Direction;)V",
                "hardware/DcMotorController.resetDeviceConfigurationForOpMode:(I)V"),
                body(DcMotorImpl.class, "resetDeviceConfigurationForOpMode"));
        // TracedServo and TracedCRServo call the SDK's own reset, which only writes these fields.
        assertEquals(Arrays.asList("limitPositionMin:D", "limitPositionMax:D", "direction:Lhardware/Servo$Direction;"),
                body(ServoImpl.class, "resetDeviceConfigurationForOpMode"));
        assertEquals(Arrays.asList("direction:Lhardware/DcMotorSimple$Direction;"),
                body(CRServoImpl.class, "resetDeviceConfigurationForOpMode"));
        for (Class<?> ex : new Class<?>[] {DcMotorImplEx.class, ServoImplEx.class, CRServoImplEx.class}) {
            for (java.lang.reflect.Method m : ex.getDeclaredMethods()) {
                assertTrue(ex.getSimpleName() + " overrides the reset", !m.getName().equals("resetDeviceConfigurationForOpMode"));
            }
        }
    }

    /** The SDK class's public void methods that the copy does not override, and so does not record. */
    private static String unrecorded(Class<?> sdk, Class<?> copy) {
        TreeSet<String> out = new TreeSet<>();
        for (Method m : sdk.getMethods()) {
            if (Modifier.isStatic(m.getModifiers()) || m.getReturnType() != void.class || m.getDeclaringClass() == Object.class) continue;
            try {
                copy.getDeclaredMethod(m.getName(), m.getParameterTypes());
            } catch (NoSuchMethodException e) {
                StringBuilder s = new StringBuilder(m.getName()).append('(');
                for (Class<?> p : m.getParameterTypes()) s.append(s.charAt(s.length() - 1) == '(' ? "" : ",").append(p.getSimpleName());
                out.add(s.append(')').toString());
            }
        }
        return out.toString();
    }

    @Test public void theCopiesLeaveOnlyTheseCallsUnrecorded() {
        // A new void method in a future SDK fails here: record it in the copy, or list it here and
        // under "What is not recorded" in the README.
        assertEquals("[close(), resetDeviceConfigurationForOpMode(), setCurrentAlert(double,CurrentUnit), "
                        + "setMotorType(MotorConfigurationType), setPIDCoefficients(RunMode,PIDCoefficients), "
                        + "setPIDFCoefficients(RunMode,PIDFCoefficients), setPositionPIDFCoefficients(double), "
                        + "setPowerFloat(), setTargetPositionTolerance(int), setVelocityPIDFCoefficients(double,double,double,double)]",
                unrecorded(DcMotorImplEx.class, TracedMotor.class));
        assertEquals("[close(), resetDeviceConfigurationForOpMode(), scaleRange(double,double), setPwmRange(PwmRange)]",
                unrecorded(ServoImplEx.class, TracedServo.class));
        assertEquals("[close(), resetDeviceConfigurationForOpMode(), setPwmRange(PwmRange)]",
                unrecorded(CRServoImplEx.class, TracedCRServo.class));
    }

    @Test public void aPulseWidthIsOneControllerCall() throws Exception {
        // TracedServo.setPulseWidth sends this call itself, since super does not compile against SDK 11.
        boolean sdkHasIt;
        try {
            ServoImplEx.class.getMethod("setPulseWidth", double.class);
            sdkHasIt = true;
        } catch (NoSuchMethodException e) {
            sdkHasIt = false;
        }
        Assume.assumeTrue("SDK 11 has no setPulseWidth", sdkHasIt);
        for (Class<?> c : new Class<?>[] {ServoImplEx.class, CRServoImplEx.class}) {
            assertEquals(Arrays.asList("getPortNumber:()I", "hardware/ServoControllerEx.setPulseWidth:(ID)V"),
                    body(c, "setPulseWidth"));
        }
    }

    @Test public void theFieldsTheCopiesReadExist() throws Exception {
        // TracingHardwareMap keeps the configured order through these; TracedMotor sets its controller.
        assertEquals(Map.class, declared(HardwareMap.class, "allDevicesMap").getType());
        assertEquals(Map.class, declared(DeviceMapping.class, "map").getType());
        assertEquals("DcMotorControllerEx", declared(DcMotorImplEx.class, "controllerEx").getType().getSimpleName());
    }

    private static Field declared(Class<?> owner, String name) throws NoSuchFieldException {
        return owner.getDeclaredField(name);
    }
}
