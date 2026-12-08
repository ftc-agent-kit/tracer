package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

/** Every run gets its own run number and its own Trace file, however the writer threads interleave. */
public class RunNumberTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    public static final class Idle extends OpMode {
        @Override public void init() {
        }

        @Override public void loop() {
        }
    }

    /**
     * A folder whose first listing holds its caller, writer 1, after it has read the folder and
     * before it can create its file: a slow card, made reproducible.
     */
    @SuppressWarnings("serial")
    static final class SlowFirstListing extends File {
        final CountDownLatch firstListed = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        final AtomicInteger listings = new AtomicInteger();
        private final AtomicReference<Thread> first = new AtomicReference<>();

        SlowFirstListing(File path) {
            super(path.getPath());
        }

        @Override public File[] listFiles() {
            File[] snapshot = super.listFiles();
            listings.incrementAndGet();
            if (first.compareAndSet(null, Thread.currentThread())) {
                firstListed.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            return snapshot;
        }
    }

    private static Set<Thread> writerThreads() {
        Set<Thread> out = new HashSet<>();
        for (Thread t : Thread.getAllStackTraces().keySet()) {
            if (t.getName().equals("Tracer-writer") && t.isAlive()) out.add(t);
        }
        return out;
    }

    /** Waits until writer 2 has listed the folder too, or is held back from doing so while writer 1 claims. */
    private static void awaitSecondWriterAtTheFolder(SlowFirstListing dir, Set<Thread> before) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 5000;
        while (true) {
            if (dir.listings.get() >= 2) return;
            for (Thread t : writerThreads()) {
                if (!before.contains(t) && t.getState() == Thread.State.BLOCKED) return;
            }
            if (System.currentTimeMillis() > deadline) throw new AssertionError("writer 2 never reached the folder");
            Thread.sleep(1);
        }
    }

    @Test public void aNextRunThatInitsWhileTheLastWriterIsStillNamingItsFileGetsItsOwnNumber() throws Exception {
        SlowFirstListing dir = new SlowFirstListing(new File(tmp.getRoot(), "tracer"));
        Harness h = new Harness(dir);
        h.opModeName = "Shooter TeleOp";

        Idle op1 = new Idle();
        h.init(op1);
        Run run1 = h.session.run();
        assertTrue("writer 1 listed the folder", dir.firstListed.await(5, TimeUnit.SECONDS));
        h.stop(op1);

        Set<Thread> before = writerThreads();
        h.opModeName = "Red Auto";
        Idle op2 = new Idle();
        h.init(op2);
        Run run2 = h.session.run();
        awaitSecondWriterAtTheFolder(dir, before);
        dir.release.countDown();
        assertTrue("writer 1 finished", run1.writer.awaitDone(5000));
        h.stop(op2);
        assertTrue("writer 2 finished", run2.writer.awaitDone(5000));

        List<String> logcat = new ArrayList<>();
        for (String l : android.util.Log.tracerLines()) logcat.add(l.split(" file=")[0]);
        assertEquals(new TreeSet<>(Arrays.asList("init run=1", "init run=2", "stop run=1", "stop run=2")),
                new TreeSet<>(logcat));
        assertEquals(4, logcat.size());

        File[] traces = dir.getAbsoluteFile().listFiles();
        assertNotNull(traces);
        assertEquals("one file per run: " + Arrays.toString(traces), 2, traces.length);
        Set<String> runs = new TreeSet<>();
        for (File f : traces) {
            TraceFile t = TraceFile.read(f);
            runs.add(t.headerValue("#run"));
            String opMode = t.headerValue("#run").equals("1") ? "Shooter_TeleOp" : "Red_Auto";
            assertTrue(f.getName(), f.getName().startsWith(String.format("%05d-%s-", Integer.parseInt(t.headerValue("#run")), opMode)));
            assertEquals("one header in " + f.getName(), 1, t.lines.stream().filter(l -> l.startsWith("#tracer")).count());
            assertNotNull("complete: " + f.getName(), t.end);
            assertEquals(Arrays.asList("init", "stop"), t.values("run:lifecycle"));
        }
        assertEquals(new TreeSet<>(Arrays.asList("1", "2")), runs);
    }
}
