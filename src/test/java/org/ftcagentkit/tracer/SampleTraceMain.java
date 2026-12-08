package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.Servo;

import org.firstinspires.ftc.robotcore.external.navigation.CurrentUnit;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/**
 * Writes {@code samples/sample-trace.txt} and {@code samples/sample-logcat.txt} from a scripted
 * TeleOp run on the desktop JVM, against the fake hub the tests use.
 *
 * <p>Usage: {@code ./gradlew sampleTrace}.
 */
public final class SampleTraceMain {
    static final class ShooterTeleOp extends OpMode {
        DcMotorEx shooter;
        DcMotor intake;
        Servo gate;
        long startMs;

        @Override public void init() {
            shooter = hardwareMap.get(DcMotorEx.class, "shooter");
            intake = hardwareMap.get(DcMotor.class, "intake");
            gate = hardwareMap.get(Servo.class, "gate");
            if (hardwareMap.tryGet(DcMotor.class, "climber") == null) {
                telemetry.addData("climber", "missing");
            }
            shooter.setMode(DcMotor.RunMode.RUN_USING_ENCODER);
            shooter.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);
            telemetry.addData("status", "initialized");
            Tracer.log("state", "IDLE");
        }

        @Override public void start() {
            startMs = System.currentTimeMillis();
        }

        @Override public void loop() {
            long ms = System.currentTimeMillis() - startMs;
            boolean spinning = ms > 300;
            shooter.setPower(spinning ? 1 : 0);
            double velocity = shooter.getVelocity();
            boolean ready = Math.abs(velocity - 1800) < 50;
            intake.setPower(gamepad1.right_trigger);
            gate.setPosition(ready && gamepad1.a ? 0.8 : 0.2);
            shooter.getCurrent(CurrentUnit.AMPS);
            telemetry.addData("velocity", "%.0f", velocity);
            telemetry.addData("ready", ready);
            telemetry.addLine(ready ? "press A to fire" : "spinning up");
            Tracer.log("state", !spinning ? "IDLE" : ready ? (gamepad1.a ? "FIRE" : "READY") : "SPINUP");
            Tracer.log("velocityError", Math.round(1800 - velocity));
            Tracer.log("ready", ready);
            telemetry.update();
            try {
                Thread.sleep(8);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        int status = 0;
        try {
            run(new File(args.length > 0 ? args[0] : "samples"));
        } catch (Throwable t) {
            t.printStackTrace();
            status = 1;
        }
        System.exit(status);
    }

    private static void run(File outDir) throws Exception {
        File dir = Files.createTempDirectory("tracer-sample").toFile();
        android.util.Log.clearTracerLines();
        // The hook's own attached line; the Harness below plays the event loop for the run.
        TracerHook.attach(new OpModeManagerNotifier() {
            @Override public OpMode registerListener(Notifications listener) {
                return null;
            }

            @Override public void unregisterListener(Notifications listener) {
            }
        }, () -> null, dir, LogSink.LOGCAT);
        Harness h = new Harness(dir);
        h.opModeName = "Shooter TeleOp";
        h.hub.read("getMotorCurrent", 0, 1.25);
        ShooterTeleOp op = new ShooterTeleOp();
        h.init(op);
        Thread.sleep(300);
        h.start(op);
        Thread.sleep(400);
        double[] ramp = {600, 1200, 1650, 1790, 1800};
        for (double v : ramp) {
            h.hub.read("getMotorVelocity", 0, v);
            h.hub.read("getMotorCurrent", 0, 1.25 + v / 1000);
            Thread.sleep(150);
        }
        h.latest1.right_trigger = 1f;
        Thread.sleep(400);
        h.latest1.a = true;
        Thread.sleep(250);
        h.latest1.a = false;
        h.latest1.right_trigger = 0f;
        Thread.sleep(600);
        h.stop(op);
        TraceFile t = h.trace();

        if (!outDir.isDirectory() && !outDir.mkdirs()) throw new IOException("cannot create " + outDir);
        File trace = new File(outDir, "sample-trace.txt");
        Files.copy(t.file.toPath(), trace.toPath(), StandardCopyOption.REPLACE_EXISTING);
        String logcat = String.join("\n", android.util.Log.tracerLines()).replace(dir.getPath(), "/sdcard/FIRST/tracer") + "\n";
        Files.write(new File(outDir, "sample-logcat.txt").toPath(), logcat.getBytes(StandardCharsets.UTF_8));
        System.out.println("wrote " + trace + " (" + trace.length() + " bytes, " + t.entries.size() + " entries)");
    }
}
