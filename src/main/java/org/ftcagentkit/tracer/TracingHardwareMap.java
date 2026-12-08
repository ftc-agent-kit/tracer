package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.hardware.CRServoImplEx;
import com.qualcomm.robotcore.hardware.DcMotorImplEx;
import com.qualcomm.robotcore.hardware.HardwareDevice;
import com.qualcomm.robotcore.hardware.HardwareMap;
import com.qualcomm.robotcore.hardware.ServoImplEx;

import com.qualcomm.robotcore.util.SerialNumber;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * The hardware map the OpMode sees during a traced run. It holds the same devices under the same
 * names as the configured map, except that each motor, servo and CR servo is a traced copy on the
 * same port. It records every lookup that fails, through {@code get}, {@code tryGet} or a typed
 * mapping such as {@code hardwareMap.dcMotor.get}.
 */
final class TracingHardwareMap extends HardwareMap {
    final HardwareMap original;
    private final Recorder rec;
    private final Map<HardwareDevice, HardwareDevice> tracedByReal = new IdentityHashMap<>();
    private final List<RunHeader.Device> devices = new ArrayList<>();
    /** True while the base {@code get} runs, which calls {@code tryGet} itself. Guarded by lock. */
    private boolean insideGet;

    TracingHardwareMap(HardwareMap original, Recorder rec, LogSink log) throws ReflectiveOperationException {
        super(original.appContext, null);
        this.original = original;
        this.rec = rec;
        replaceMappings();
        copyDevices(log);
    }

    List<RunHeader.Device> devices() {
        return devices;
    }

    private void replaceMappings() throws IllegalAccessException {
        for (Field f : HardwareMap.class.getFields()) {
            if (f.getType() != DeviceMapping.class || Modifier.isStatic(f.getModifiers())) continue;
            DeviceMapping<?> old = (DeviceMapping<?>) f.get(this);
            int index = indexOfIdentity(allDeviceMappings, old);
            if (index < 0) continue;
            DeviceMapping<?> replacement = tracing(old.getDeviceTypeClass());
            f.set(this, replacement);
            allDeviceMappings.set(index, replacement);
        }
    }

    private <T extends HardwareDevice> TracingMapping<T> tracing(Class<T> type) {
        return new TracingMapping<>(type);
    }

    /**
     * Copies every name's devices in the configured map's own order, and each typed mapping's
     * entries as they are, so a lookup that has two drivers to choose from picks the same one.
     * The public ways to read either order initialize I2C devices, so this reads the SDK's fields.
     */
    @SuppressWarnings({"unchecked", "rawtypes"})
    private void copyDevices(LogSink log) throws ReflectiveOperationException {
        Map<String, List<HardwareDevice>> byName = (Map<String, List<HardwareDevice>>) field(HardwareMap.class, "allDevicesMap").get(original);
        for (Map.Entry<String, List<HardwareDevice>> entry : byName.entrySet()) {
            String n = entry.getKey();
            for (HardwareDevice real : entry.getValue()) {
                HardwareDevice device = tracedByReal.get(real);
                if (device == null) {
                    Set<String> names = original.getNamesOf(real);
                    device = traced(real, names.isEmpty() ? n : new TreeSet<>(names).first(), log);
                    tracedByReal.put(real, device);
                }
                devices.add(new RunHeader.Device(n, real.getClass().getSimpleName(), device != real));
                put(n, device);
            }
        }
        Field mappingContents = field(DeviceMapping.class, "map");
        for (int i = 0; i < original.allDeviceMappings.size() && i < allDeviceMappings.size(); i++) {
            Map<String, HardwareDevice> from = (Map<String, HardwareDevice>) mappingContents.get(original.allDeviceMappings.get(i));
            for (Map.Entry<String, HardwareDevice> entry : from.entrySet()) {
                HardwareDevice copy = tracedByReal.get(entry.getValue());
                ((DeviceMapping) allDeviceMappings.get(i)).putLocal(entry.getKey(), copy == null ? entry.getValue() : copy);
            }
        }
    }

    private static Field field(Class<?> owner, String name) throws NoSuchFieldException {
        Field f = owner.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private HardwareDevice traced(HardwareDevice real, String name, LogSink log) {
        try {
            Class<?> c = real.getClass();
            if (c == DcMotorImplEx.class) return new TracedMotor((DcMotorImplEx) real, name, rec);
            if (c == ServoImplEx.class) return new TracedServo((ServoImplEx) real, name, rec);
            if (c == CRServoImplEx.class) return new TracedCRServo((CRServoImplEx) real, name, rec);
        } catch (Throwable t) {
            rec.fault(t);
            log.warn("could not trace device " + name + "; it is passed through unrecorded", t);
        }
        return real;
    }

    @Override public <T> T get(Class<? extends T> classOrInterface, String deviceName) {
        synchronized (lock) {
            insideGet = true;
            try {
                return super.get(classOrInterface, deviceName);
            } catch (IllegalArgumentException e) {
                rec.lookupFailed(Recorder.LOOKUP_GET, classOrInterface, deviceName);
                throw e;
            } finally {
                insideGet = false;
            }
        }
    }

    @Override public <T> T tryGet(Class<? extends T> classOrInterface, String deviceName) {
        synchronized (lock) {
            T result = super.tryGet(classOrInterface, deviceName);
            if (result == null && !insideGet) {
                rec.lookupFailed(Recorder.LOOKUP_TRY_GET, classOrInterface, deviceName);
            }
            return result;
        }
    }

    @Override public HardwareDevice get(String deviceName) {
        try {
            return super.get(deviceName);
        } catch (IllegalArgumentException e) {
            rec.lookupFailed(Recorder.LOOKUP_GET, null, deviceName);
            throw e;
        }
    }

    /** Serial numbers are not copied, so this asks the configured map and swaps in the copy. */
    @Override public <T> T get(Class<? extends T> classOrInterface, SerialNumber serialNumber) {
        T real = original.get(classOrInterface, serialNumber);
        HardwareDevice traced = real == null ? null : tracedByReal.get(real);
        return traced == null ? real : classOrInterface.cast(traced);
    }

    private static int indexOfIdentity(List<?> list, Object o) {
        for (int i = 0; i < list.size(); i++) if (list.get(i) == o) return i;
        return -1;
    }

    private final class TracingMapping<T extends HardwareDevice> extends DeviceMapping<T> {
        TracingMapping(Class<T> type) {
            super(type);
        }

        @Override public T get(String deviceName) {
            try {
                return super.get(deviceName);
            } catch (IllegalArgumentException e) {
                rec.lookupFailed(Recorder.LOOKUP_MAPPING_GET, getDeviceTypeClass(), deviceName);
                throw e;
            }
        }
    }
}
