package org.ftcagentkit.tracer;

/**
 * The two calls a team may add to its own code. Both do nothing when no Tracer is attached or no
 * OpMode is running, and neither ever throws.
 *
 * <p>{@code Tracer.log(name, value)} records a Team Event under {@code log:<name>}. It keeps the
 * name and value as given and writes them later on the Tracer's own thread, so it is safe to call
 * every loop.
 *
 * <p>{@code Tracer.loopStart()} marks the top of one loop iteration. A {@code LinearOpMode} needs
 * it for loop time; an iterative {@code OpMode} is timed without it.
 */
public final class Tracer {
    private Tracer() {
    }

    public static void log(String name, double value) {
        Run run = Run.current;
        if (run != null) run.recorder.log(name, value);
    }

    public static void log(String name, boolean value) {
        Run run = Run.current;
        if (run != null) run.recorder.log(name, value);
    }

    public static void log(String name, String value) {
        Run run = Run.current;
        if (run != null) run.recorder.log(name, value);
    }

    public static void loopStart() {
        Run run = Run.current;
        if (run == null) return;
        try {
            run.loop.onLoopStart();
        } catch (Throwable t) {
            run.recorder.fault(t);
        }
    }
}
