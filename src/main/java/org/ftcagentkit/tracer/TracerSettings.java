package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManager;
import com.qualcomm.robotcore.eventloop.opmode.OpModeRegistrar;

import org.firstinspires.ftc.robotcore.internal.opmode.OpModeMeta;

import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * A Driver Station OpMode that shows and changes the {@link TracerMode} and runs the
 * {@link SelfTest}, so a team can turn the Tracer down or off at an event without a laptop or a
 * rebuild. Everything happens during init; start is not needed. The Tracer does not trace this
 * OpMode.
 */
public final class TracerSettings extends LinearOpMode {
    static final String NAME = "Tracer: Settings and Self-Test";
    static final String GROUP = "Tracer";
    private static final long REFRESH_MS = 20;

    private final File dir;
    private final BooleanSupplier attached;

    public TracerSettings() {
        this(TracerHook.folder(), TracerHook::attached);
    }

    TracerSettings(File dir, BooleanSupplier attached) {
        this.dir = dir;
        this.attached = attached;
    }

    @OpModeRegistrar
    public static void register(OpModeManager manager) {
        manager.register(new OpModeMeta.Builder()
                .setName(NAME)
                .setGroup(GROUP)
                .setFlavor(OpModeMeta.Flavor.TELEOP)
                .build(), TracerSettings.class);
    }

    @Override public void runOpMode() {
        TracerMode mode = TracerMode.read(dir, LogSink.LOGCAT);
        String saveProblem = null;
        List<String> selfTest = null;
        boolean wasUp = false;
        boolean wasDown = false;
        boolean wasX = false;

        while (opModeInInit() || opModeIsActive()) {
            boolean up = gamepad1.dpad_up;
            boolean down = gamepad1.dpad_down;
            boolean x = gamepad1.x;
            TracerMode wanted = up && !wasUp ? mode.more() : down && !wasDown ? mode.less() : mode;
            if (wanted != mode) {
                try {
                    wanted.save(dir);
                    saveProblem = null;
                } catch (IOException | RuntimeException e) {
                    saveProblem = e.toString();
                }
                mode = TracerMode.read(dir, LogSink.LOGCAT);
            }
            if (x && !wasX) selfTest = SelfTest.run(dir).lines();
            wasUp = up;
            wasDown = down;
            wasX = x;

            telemetry.addLine("Tracer attached: " + (attached.getAsBoolean() ? "yes"
                    : "NO, nothing is recorded until the Tracer attaches. Try Restart Robot."));
            telemetry.addLine("Mode: " + mode + "   (dpad up records more, down less)");
            telemetry.addLine("  OFF: no Trace.");
            telemetry.addLine("  LOG_ONLY: lifecycle, gamepads, Tracer.log, loopStart.");
            telemetry.addLine("  FULL: also motors, servos and telemetry.");
            telemetry.addLine("A new mode applies from the next init.");
            if (saveProblem != null) telemetry.addLine("Could not save the mode: " + saveProblem);
            telemetry.addLine("Folder: " + dir.getPath());
            telemetry.addLine();
            if (selfTest == null) {
                telemetry.addLine("Press X to run the self-test.");
            } else {
                telemetry.addLine("Self-test (X to run again):");
                for (String line : selfTest) telemetry.addLine("  " + line);
            }
            telemetry.update();
            sleep(REFRESH_MS);
        }
    }
}
