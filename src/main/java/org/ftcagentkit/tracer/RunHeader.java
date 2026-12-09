package org.ftcagentkit.tracer;

import java.util.List;

/** What the writer puts at the top of a Trace, gathered at init on the event-loop thread. */
final class RunHeader {
    final String opModeName;
    final String opModeClass;
    final String opModeKind;
    final TracerMode mode;
    final long wallMillis;
    final List<Device> devices;

    RunHeader(String opModeName, String opModeClass, String opModeKind, TracerMode mode, long wallMillis,
              List<Device> devices) {
        this.opModeName = opModeName;
        this.opModeClass = opModeClass;
        this.opModeKind = opModeKind;
        this.mode = mode;
        this.wallMillis = wallMillis;
        this.devices = devices;
    }

    static final class Device {
        final String name;
        final String type;
        final boolean recorded;

        Device(String name, String type, boolean recorded) {
            this.name = name;
            this.type = type;
            this.recorded = recorded;
        }
    }
}
