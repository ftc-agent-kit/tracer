package org.ftcagentkit.tracer;

import java.util.List;

/**
 * The record names of one traced device, and their ids in the run that records it. A device copy
 * lives as long as the SDK's own device, across runs, so each run binds the copy to its recorder
 * at begin and unbinds it at stop. An unbound copy records nothing.
 */
final class DeviceNames {
    private static final Bound UNBOUND = new Bound(null, null);

    private final String[] fullNames;
    private volatile Bound bound = UNBOUND;

    DeviceNames(String device, List<String> methods) {
        fullNames = new String[methods.size()];
        for (int i = 0; i < fullNames.length; i++) fullNames[i] = Recorder.DEVICE + device + "." + methods.get(i);
    }

    /** Adds one method name to a device class's list and returns its slot. */
    static int slot(List<String> methods, String method) {
        methods.add(method);
        return methods.size() - 1;
    }

    /** Adds {@code prefix + unit} for every unit and returns the slot of the first; a unit's slot adds its ordinal. */
    static int slots(List<String> methods, String prefix, Enum<?>[] units) {
        int first = methods.size();
        for (Enum<?> u : units) methods.add(prefix + u.name());
        return first;
    }

    void bind(Recorder rec) {
        int[] ids = new int[fullNames.length];
        for (int i = 0; i < ids.length; i++) ids[i] = rec.fixedName(fullNames[i]);
        bound = new Bound(rec, ids);
    }

    void unbind(Recorder rec) {
        if (bound.rec == rec) bound = UNBOUND;
    }

    void num(int slot, double value) {
        Bound b = bound;
        if (b.rec != null) b.rec.num(b.ids[slot], value);
    }

    void bool(int slot, boolean value) {
        Bound b = bound;
        if (b.rec != null) b.rec.bool(b.ids[slot], value);
    }

    void text(int slot, String value) {
        Bound b = bound;
        if (b.rec != null) b.rec.text(b.ids[slot], value);
    }

    private static final class Bound {
        final Recorder rec;
        final int[] ids;

        Bound(Recorder rec, int[] ids) {
            this.rec = rec;
            this.ids = ids;
        }
    }
}
