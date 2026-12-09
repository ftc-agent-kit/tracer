package org.ftcagentkit.tracer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Measures, on the hub itself, the facts the Tracer's README could only claim from a desktop:
 * whether the Trace folder can be written, how long a forced write to storage takes, and what one
 * record costs on the calling thread. It also reports the folder's free space and its newest Trace.
 */
final class SelfTest {
    static final String PROBE_FILE = "selftest.tmp";
    private static final int PROBE_BYTES = 4096;
    private static final int BURSTS = 20;
    private static final int CALLS_PER_BURST = 4000;

    /** Null when the folder could be written. */
    final String folderProblem;
    final double syncMs;
    final long freeBytes;
    final int traces;
    final long traceBytes;
    /** Null when the folder holds no Trace. */
    final String newestTrace;
    final boolean newestComplete;
    final double recordNs;

    private SelfTest(String folderProblem, double syncMs, long freeBytes, int traces, long traceBytes,
                     String newestTrace, boolean newestComplete, double recordNs) {
        this.folderProblem = folderProblem;
        this.syncMs = syncMs;
        this.freeBytes = freeBytes;
        this.traces = traces;
        this.traceBytes = traceBytes;
        this.newestTrace = newestTrace;
        this.newestComplete = newestComplete;
        this.recordNs = recordNs;
    }

    static SelfTest run(File dir) {
        String problem = null;
        double syncMs = Double.NaN;
        try {
            syncMs = probeWrite(dir);
        } catch (IOException | RuntimeException e) {
            problem = e.toString();
        }

        List<TraceFiles.Existing> stored = TraceFiles.existing(dir);
        long traceBytes = 0;
        for (TraceFiles.Existing t : stored) traceBytes += t.bytes;
        File newest = stored.isEmpty() ? null : stored.get(stored.size() - 1).file;
        return new SelfTest(problem, syncMs, dir.getUsableSpace(), stored.size(), traceBytes,
                newest == null ? null : newest.getName(), newest != null && TraceFiles.complete(newest), recordNanos());
    }

    List<String> lines() {
        List<String> out = new ArrayList<>();
        out.add(folderProblem == null
                ? String.format(Locale.US, "Folder writable: yes, forced write %.1f ms", syncMs)
                : "Folder writable: NO, " + folderProblem);
        out.add(String.format(Locale.US, "Free space: %d MiB", freeBytes >> 20));
        out.add(String.format(Locale.US, "Traces: %d, %d MiB", traces, traceBytes >> 20));
        out.add(newestTrace == null ? "Newest Trace: none"
                : "Newest Trace: " + newestTrace + (newestComplete ? ", complete" : ", NO #end line"));
        out.add(String.format(Locale.US, "One record: %.0f ns on this thread", recordNs));
        return out;
    }

    /** Writes, forces to storage and deletes a small file; returns how long the force took. */
    private static double probeWrite(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("cannot create " + dir);
        }
        File probe = new File(dir, PROBE_FILE);
        try {
            try (FileOutputStream out = new FileOutputStream(probe)) {
                out.write(new byte[PROBE_BYTES]);
                long t0 = System.nanoTime();
                out.getFD().sync();
                return (System.nanoTime() - t0) / 1e6;
            }
        } finally {
            if (probe.exists() && !probe.delete()) probe.deleteOnExit();
        }
    }

    /** Mean cost of one {@link Recorder#num} call, the record every device command adds, after one warmup burst. */
    static double recordNanos() {
        Recorder rec = new Recorder(CALLS_PER_BURST, 8);
        int id = rec.fixedName("selftest");
        Recorder.Batch spare = new Recorder.Batch(CALLS_PER_BURST);
        long total = 0;
        for (int burst = 0; burst <= BURSTS; burst++) {
            long t0 = System.nanoTime();
            for (int i = 0; i < CALLS_PER_BURST; i++) rec.num(id, i);
            long elapsed = System.nanoTime() - t0;
            Recorder.Batch full = rec.swap(spare);
            full.clear();
            spare = full;
            if (burst > 0) total += elapsed;
        }
        return total / (double) (BURSTS * CALLS_PER_BURST);
    }
}
