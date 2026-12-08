package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.TreeSet;
import java.util.concurrent.atomic.AtomicInteger;

/** The per-run size limit and its marker, and deletion of the oldest Traces past the total. */
public class TraceLimitsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    static final class Chatty extends OpMode {
        final AtomicInteger loops = new AtomicInteger();

        @Override public void init() {
        }

        @Override public void loop() {
            int n = loops.getAndIncrement();
            Tracer.log("counter", n);
            telemetry.addData("counter", n);
        }
    }

    @Test public void stopsRecordingAtTheRunLimitAndWritesTheMarker() throws Exception {
        long runLimit = 16 * 1024;
        Harness h = new Harness(tmp.getRoot(), runLimit, 1024 * 1024, true);
        Chatty op = new Chatty();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 1000);
        h.stop(op);
        TraceFile t = h.trace();

        assertNotNull("marker written", t.truncated);
        assertEquals(String.valueOf(runLimit), t.truncated[2]);
        int marker = t.lines.indexOf(String.join("\t", t.truncated));
        for (int i = marker + 1; i < t.lines.size(); i++) {
            assertTrue("only the summary follows the marker: " + t.lines.get(i), t.lines.get(i).startsWith("#"));
            assertFalse(t.lines.get(i).startsWith("#count"));
        }
        long bytesBeforeEnd = Long.parseLong(t.end[3]);
        long summaryStart = 0;
        for (int i = 0; i <= marker; i++) summaryStart += t.lines.get(i).getBytes("UTF-8").length + 1;
        assertTrue("entries and marker fit the limit: " + summaryStart, summaryStart <= runLimit);
        assertTrue(bytesBeforeEnd >= summaryStart);
        assertEquals("the stop entry is past the marker", Arrays.asList("init", "start"), t.values("run:lifecycle"));
        assertTrue("summary still written", t.summary.containsKey("log:counter"));
        assertTrue("counts stop at the marker", t.summary.get("log:counter").calls < op.loops.get());

        List<String> logcat = android.util.Log.tracerLines();
        String stop = logcat.get(logcat.size() - 1);
        assertTrue(stop, stop.startsWith("stop run=1 ") && stop.contains(" truncated=true "));
        assertTrue(stop, stop.contains(" bytes=" + t.file.length() + " "));
    }

    @Test public void deletesTheOldestTracesPastTheTotal() throws Exception {
        File dir = tmp.getRoot();
        for (int run = 1; run <= 5; run++) write(new File(dir, String.format("%05d-Old-20260101-00000%d.txt", run, run)), 10_000);
        File notOurs = new File(dir, "notes.txt");
        write(notOurs, 50_000);

        TraceFiles files = new TraceFiles(dir, 16_000, 40_000);
        TraceFiles.Opened next = files.next("Next OpMode", 0);

        assertEquals(6, next.run);
        assertTrue(next.file.getName(), next.file.getName().startsWith("00006-Next_OpMode-"));
        assertEquals("oldest deleted until a full run fits under the total, then the new Trace created",
                new TreeSet<>(Arrays.asList("00004-Old-20260101-000004.txt", "00005-Old-20260101-000005.txt", "notes.txt",
                        next.file.getName())),
                new TreeSet<>(Arrays.asList(dir.list())));
        assertEquals(0, next.file.length());
    }

    @Test public void neverDeletesATraceWhoseWriterIsStillGoing() throws Exception {
        File dir = tmp.getRoot();
        TraceFiles files = new TraceFiles(dir, 16_000, 20_000);
        TraceFiles.Opened live = files.next("Slow Writer", 0);
        write(live.file, 10_000);
        TraceFiles.Opened next = files.next("Next OpMode", 0);

        assertEquals(2, next.run);
        assertEquals("the live Trace is kept", 10_000, live.file.length());
        TraceFiles.release(live);
        TraceFiles.release(next);
        TraceFiles.Opened third = files.next("Third", 0);
        assertEquals(3, third.run);
        assertEquals("once released, the oldest Trace is deleted again",
                new TreeSet<>(Arrays.asList(next.file.getName(), third.file.getName())),
                new TreeSet<>(Arrays.asList(dir.list())));
    }

    @Test public void aRunNumberIsNeverClaimedTwiceInOneAppSessionEvenIfItsFileIsDeleted() throws Exception {
        File dir = tmp.getRoot();
        TraceFiles files = new TraceFiles(dir, 16_000, 1_000_000);
        TraceFiles.Opened first = files.next("Auto", 0);
        TraceFiles.release(first);
        assertTrue(first.file.delete());

        TraceFiles afterRestartRobot = new TraceFiles(dir, 16_000, 1_000_000);
        assertEquals(2, afterRestartRobot.next("Auto", 0).run);
    }

    @Test public void runNumbersKeepRisingAfterDeletion() throws Exception {
        Harness h = new Harness(tmp.getRoot(), 8 * 1024, 20 * 1024, true);
        for (int run = 1; run <= 6; run++) {
            Chatty op = new Chatty();
            h.init(op);
            h.start(op);
            Harness.await(op, () -> op.loops.get() >= 400);
            h.stop(op);
            assertEquals(String.valueOf(run), h.trace().headerValue("#run"));
        }
        String[] left = tmp.getRoot().list();
        long total = 0;
        for (File f : tmp.getRoot().listFiles()) total += f.length();
        assertTrue("older runs deleted: " + Arrays.toString(left), left.length < 6);
        assertTrue("total " + total, total <= 20 * 1024 + 4 * 1024);
    }

    private static void write(File f, int bytes) throws IOException {
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(new byte[bytes]);
        }
    }
}
