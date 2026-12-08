package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Replays the model's counterexamples for F1 and F2 against the real Session, Run, TraceWriter
 * and TraceFiles, with the test Harness standing in for the SDK. Each scenario prints what
 * happened and "REPRODUCED" or "NOT REPRODUCED".
 */
final class Replay {
    public static final class Idle extends OpMode {
        @Override public void init() {
        }

        @Override public void loop() {
        }
    }

    /**
     * A folder whose first listing, made by writer 1, holds writer 1 after TraceFiles.next has
     * read the folder and before the writer creates its file: a slow card, made reproducible.
     */
    static final class SlowFirstListing extends File {
        final CountDownLatch writer1Listed = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        private final AtomicReference<Thread> first = new AtomicReference<>();

        SlowFirstListing(String path) {
            super(path);
        }

        @Override public File[] listFiles() {
            File[] snapshot = super.listFiles();
            if (first.compareAndSet(null, Thread.currentThread())) {
                writer1Listed.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return snapshot;
        }
    }

    static void deleteTree(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteTree(c);
        f.delete();
    }

    public static void main(String[] args) throws Exception {
        boolean f1 = ownRunNumber();
        boolean f2 = untracedRunAcrossRestart();
        System.exit(f1 && f2 ? 0 : 1);
    }

    /** F1: init 1, stop 1, init 2 before writer 1 has created its file. */
    static boolean ownRunNumber() throws Exception {
        System.out.println("== F1 own-run-number");
        android.util.Log.clearTracerLines();
        File base = Files.createTempDirectory("tracer-replay").toFile();
        SlowFirstListing dir = new SlowFirstListing(new File(base, "tracer").getPath());
        Harness h = new Harness(dir, TraceFiles.DEFAULT_RUN_LIMIT, TraceFiles.DEFAULT_TOTAL_LIMIT, true);
        h.opModeName = "Shooter TeleOp";

        Idle op1 = new Idle();
        h.init(op1);
        Run run1 = h.session.run();
        if (!dir.writer1Listed.await(5, TimeUnit.SECONDS)) throw new AssertionError("writer 1 never listed the folder");
        System.out.println("1. SDK inits OpMode 1; writer 1 lists the folder and is held before it creates its file");
        h.stop(op1);
        System.out.println("2. SDK stops OpMode 1 (Session.onOpModePostStop -> Run.stop)");

        Idle op2 = new Idle();
        h.init(op2);
        Run run2 = h.session.run();
        long deadline = System.currentTimeMillis() + 5000;
        while (run2.writer.opened() == null) {
            if (System.currentTimeMillis() > deadline) throw new AssertionError("writer 2 never opened");
            Thread.sleep(2);
        }
        System.out.println("3. SDK inits OpMode 2; writer 2 lists the folder and creates " + run2.writer.opened().file.getName());
        dir.release.countDown();
        if (!run1.writer.awaitDone(5000)) throw new AssertionError("writer 1 did not finish");
        System.out.println("4. writer 1 resumes and creates " + run1.writer.opened().file.getName());
        h.stop(op2);
        if (!run2.writer.awaitDone(5000)) throw new AssertionError("writer 2 did not finish");
        System.out.println("5. SDK stops OpMode 2");

        int n1 = run1.writer.opened().run;
        int n2 = run2.writer.opened().run;
        boolean sameFile = run1.writer.opened().file.equals(run2.writer.opened().file);
        System.out.println("run numbers: run 1 = " + n1 + ", run 2 = " + n2 + "; same file: " + sameFile);
        for (String l : android.util.Log.tracerLines()) System.out.println("  logcat: " + l.split("\n")[0]);
        if (sameFile) {
            List<String> lines = Files.readAllLines(run2.writer.opened().file.toPath(), StandardCharsets.UTF_8);
            long headers = lines.stream().filter(l -> l.startsWith("#tracer")).count();
            long ends = lines.stream().filter(l -> l.startsWith("#end")).count();
            System.out.println("  the one file holds " + lines.size() + " lines, " + headers + " #tracer header(s), "
                    + ends + " #end line(s); one run's Trace is lost or mixed into the other");
        }
        deleteTree(base);
        boolean reproduced = n1 == n2;
        System.out.println(reproduced ? "REPRODUCED F1" : "NOT REPRODUCED F1");
        return reproduced;
    }

    /** F2: a run the Tracer could not set up, then Restart Robot before onOpModePostStop reaches the old Session. */
    static boolean untracedRunAcrossRestart() {
        System.out.println("== F2 stop-line-comes-untraced");
        android.util.Log.clearTracerLines();
        AtomicReference<OpModeManagerNotifier.Notifications> listener = new AtomicReference<>();
        OpModeManagerNotifier manager = new OpModeManagerNotifier() {
            @Override public OpMode registerListener(Notifications l) {
                listener.set(l);
                return null;
            }

            @Override public void unregisterListener(Notifications l) {
                listener.compareAndSet(l, null);
            }
        };
        File folder = new File(System.getProperty("java.io.tmpdir"), "tracer-replay-f2");
        TracerHook.attach(manager, () -> {
            throw new IllegalStateException("no active OpMode name");
        }, folder, LogSink.LOGCAT);
        OpModeManagerNotifier.Notifications session1 = listener.get();
        Idle op1 = new Idle();
        session1.onOpModePreInit(op1);
        System.out.println("1. SDK inits OpMode 1; Run.begin throws, so the run is untraced");
        TracerHook.attach(manager, () -> "Next", folder, LogSink.LOGCAT);
        System.out.println("2. Restart Robot: TracerHook.attach unregisters and closes the old Session");
        boolean stopLine = false;
        for (String l : android.util.Log.tracerLines()) {
            System.out.println("  logcat: " + l.split("\n")[0]);
            if (l.startsWith("stop run=")) stopLine = true;
        }
        deleteTree(folder);
        boolean reproduced = !stopLine;
        System.out.println(reproduced ? "REPRODUCED F2: OpMode 1 is over and has no stop line"
                : "NOT REPRODUCED F2");
        return reproduced;
    }
}
