package org.ftcagentkit.tracer;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.SyncFailedException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * The one thread per run that touches the file. Every tick it samples the gamepads; every fifth
 * tick it takes the filled batch from the {@link Recorder} and writes it out. It owns the
 * change-only filter (the last value written for each name) and the per-second call counts.
 */
final class TraceWriter implements Runnable {
    static final int FORMAT_VERSION = 2;
    static final long TICK_MS = 20;
    static final int TICKS_PER_DRAIN = 5;
    /** A power cut loses at most about this much of the Trace. */
    static final long SYNC_EVERY_MS = 1000;
    /**
     * Below the OpMode thread's 0, so file work never takes a core from it. Not
     * THREAD_PRIORITY_BACKGROUND (10): from 10 up, Android also moves the thread into its background
     * cgroup, where a busy hub can starve the writer until the batch overflows.
     */
    static final int WRITER_NICE = 5;
    /** Room kept under the per-run limit for the truncation marker. */
    private static final int MARKER_ROOM = 256;

    private final Recorder recorder;
    private final TraceFiles files;
    private final RunHeader header;
    private final GamepadSampler gamepads;
    private final LoopClock loop;
    private final LogSink log;
    private final Thread thread;
    private final CountDownLatch done = new CountDownLatch(1);
    private volatile boolean stopRequested;
    private volatile TraceFiles.Opened opened;

    private LineOut out;
    private Recorder.Batch spare;
    private String[] names = new String[0];

    private byte[] lastKind = new byte[0];
    private long[] lastBits = new long[0];
    private String[] lastText = new String[0];
    private long[] calls = new long[0];
    private long[] changes = new long[0];

    private int[] secondCalls = new int[0];
    private int[] touched = new int[0];
    private int touchedCount;
    private long second;

    private long entries;
    private long dropped;
    private boolean truncated;
    private long lastSyncNs;
    private long syncMaxNs = -1;
    private boolean syncFailed;
    private long loopCount;
    private double loopSum;
    private double loopMin = Double.POSITIVE_INFINITY;
    private double loopMax = Double.NEGATIVE_INFINITY;
    private final Map<String, long[]> failedLookups = new LinkedHashMap<>();

    TraceWriter(Recorder recorder, int batchCapacity, TraceFiles files, RunHeader header,
                GamepadSampler gamepads, LoopClock loop, LogSink log) {
        this.recorder = recorder;
        this.files = files;
        this.header = header;
        this.gamepads = gamepads;
        this.loop = loop;
        this.log = log;
        this.spare = new Recorder.Batch(batchCapacity);
        this.thread = new Thread(this, "Tracer-writer");
        this.thread.setDaemon(true);
    }

    void start() {
        thread.start();
    }

    void requestStop() {
        stopRequested = true;
    }

    boolean awaitDone(long millis) throws InterruptedException {
        return done.await(millis, TimeUnit.MILLISECONDS);
    }

    TraceFiles.Opened opened() {
        return opened;
    }

    @Override public void run() {
        try {
            android.os.Process.setThreadPriority(WRITER_NICE);
        } catch (Throwable ignored) {
            // The writer then runs at the default priority, as before.
        }
        try {
            open();
            int tick = 0;
            while (true) {
                boolean stopping = stopRequested;
                if (gamepads != null) gamepads.sample();
                if (stopping || ++tick % TICKS_PER_DRAIN == 0) {
                    drain();
                    if (stopping) out.flush();
                    else if (System.nanoTime() - lastSyncNs >= SYNC_EVERY_MS * 1_000_000L) sync();
                    else out.flush();
                }
                if (stopping) break;
                try {
                    Thread.sleep(TICK_MS);
                } catch (InterruptedException e) {
                    stopRequested = true;
                }
            }
            finish();
        } catch (Throwable t) {
            recorder.stopAccepting();
            TraceFiles.Opened o = opened;
            try {
                log.warn("writer failed run=" + (o == null ? "?" : o.run) + " opmode=" + header.opModeName, t);
            } catch (Throwable ignored) {
                // An exception that leaves this thread would end the app on Android.
            }
            if (out != null) {
                try {
                    out.close();
                } catch (IOException ignored) {
                    // Already failing; the warning above is the report.
                }
            }
            awaitStopRequest();
            try {
                log.info(failedStopLine(o, header.opModeName));
            } catch (Throwable ignored) {
                // Nothing is left to report to.
            }
        } finally {
            TraceFiles.Opened o = opened;
            if (o != null) TraceFiles.release(o);
            done.countDown();
        }
    }

    /** The stop line of a run whose Trace is missing or incomplete; {@code o} is null if no file was named. */
    static String failedStopLine(TraceFiles.Opened o, String opModeName) {
        return "stop run=" + (o == null ? "?" : String.valueOf(o.run)) + " file=" + (o == null ? "?" : o.file.getPath())
                + " failed=true opmode=" + opModeName;
    }

    /** Holds the failed stop line until the OpMode stops, so a stop line always means the run is over. */
    private void awaitStopRequest() {
        while (!stopRequested) {
            try {
                Thread.sleep(TICK_MS);
            } catch (InterruptedException e) {
                return;
            }
        }
    }

    private void open() throws IOException {
        TraceFiles.Opened o = files.next(header.opModeName, header.wallMillis);
        opened = o;
        out = new LineOut(new FileOutputStream(o.file));
        out.text("#tracer").tab().integer(FORMAT_VERSION).endLine();
        out.text("#run").tab().integer(o.run).endLine();
        out.text("#opmode").tab().text(header.opModeName).endLine();
        out.text("#opmodeClass").tab().text(header.opModeClass).endLine();
        out.text("#opmodeKind").tab().text(header.opModeKind).endLine();
        out.text("#mode").tab().text(header.mode.name()).endLine();
        out.text("#hubTime").tab()
                .text(new SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS Z", Locale.US).format(new Date(header.wallMillis)))
                .endLine();
        out.text("#limits").tab().integer(files.runLimit).tab().integer(files.totalLimit).endLine();
        out.text("#columns").tab().text("ms").tab().text("name").tab().text("value").endLine();
        for (RunHeader.Device d : header.devices) {
            out.text("#device").tab().text(d.name).tab().text(d.type).tab()
                    .text(d.recorded ? "recorded" : "not recorded").endLine();
        }
        out.flush();
        log.info("init run=" + o.run + " file=" + o.file + " mode=" + header.mode + " opmode=" + header.opModeName);
    }

    /** A storage that cannot sync still gets every byte written; the Trace only loses its power-cut guard. */
    private void sync() throws IOException {
        if (syncFailed) {
            out.flush();
            return;
        }
        long start = System.nanoTime();
        try {
            out.sync();
        } catch (SyncFailedException e) {
            syncFailed = true;
            log.warn("cannot sync run=" + opened.run + "; the Trace is written but a power cut can lose its end", e);
            return;
        }
        lastSyncNs = System.nanoTime();
        syncMaxNs = Math.max(syncMaxNs, lastSyncNs - start);
    }

    private void drain() throws IOException {
        Recorder.Batch batch = recorder.swap(spare);
        names = batch.names;
        grow(batch.nameCount);
        dropped = batch.dropped;
        for (int i = 0; i < batch.size; i++) {
            process(batch, i);
        }
        long swapSecond = (batch.swapNs - recorder.t0) / 1_000_000_000L;
        if (swapSecond > second) {
            emitCounts();
            second = swapSecond;
        }
        batch.clear();
        spare = batch;
    }

    private void process(Recorder.Batch b, int i) throws IOException {
        long sinceInit = b.ns[i] - recorder.t0;
        long recordSecond = sinceInit / 1_000_000_000L;
        if (recordSecond != second) {
            emitCounts();
            second = recordSecond;
        }
        int id = b.id[i];
        calls[id]++;
        if (secondCalls[id]++ == 0) touched[touchedCount++] = id;

        byte kind = b.kind[i];
        long bits = 0;
        String text = null;
        switch (kind) {
            case Recorder.NUM:
                bits = Double.doubleToLongBits(b.num[i]);
                break;
            case Recorder.BOOL:
                bits = b.num[i] != 0 ? 1 : 0;
                break;
            case Recorder.TEXT:
                text = b.a[i] == null ? "null" : (String) b.a[i];
                break;
            case Recorder.CHAR:
                text = String.valueOf((char) b.num[i]);
                kind = Recorder.TEXT;
                break;
            case Recorder.LOOKUP:
                text = lookupText((int) b.num[i], (Class<?>) b.a[i], (String) b.b[i]);
                kind = Recorder.TEXT;
                long[] count = failedLookups.get(text);
                if (count == null) failedLookups.put(text, new long[] {1});
                else count[0]++;
                break;
            default:
                return;
        }
        if (id == recorder.loopMs && kind == Recorder.NUM) {
            double ms = b.num[i];
            loopCount++;
            loopSum += ms;
            loopMin = Math.min(loopMin, ms);
            loopMax = Math.max(loopMax, ms);
        }

        boolean changed = lastKind[id] != kind
                || (kind == Recorder.TEXT ? !text.equals(lastText[id]) : lastBits[id] != bits);
        if (!changed) return;
        lastKind[id] = kind;
        lastBits[id] = bits;
        lastText[id] = text;
        changes[id]++;

        if (truncated) return;
        out.millis(sinceInit / 1000).tab().text(names[id]).tab();
        writeValue(kind, bits, text);
        if (commit(sinceInit)) {
            entries++;
            if (id == recorder.lifecycle && Recorder.START.equals(text)) {
                TraceFiles.Opened o = opened;
                log.info("start run=" + o.run + " file=" + o.file + " opmode=" + header.opModeName);
            }
        }
    }

    private void emitCounts() throws IOException {
        for (int k = 0; k < touchedCount; k++) {
            int id = touched[k];
            if (!truncated) {
                out.text("#count").tab().integer(second).tab().text(names[id]).tab().integer(secondCalls[id]);
                commit((second + 1) * 1_000_000_000L);
            }
            secondCalls[id] = 0;
        }
        touchedCount = 0;
    }

    /** Writes the built line unless it would pass the per-run limit; then writes the marker once. */
    private boolean commit(long sinceInitNs) throws IOException {
        if (truncated) {
            out.discardLine();
            return false;
        }
        if (out.written() + out.pendingLineBytes() > files.runLimit - MARKER_ROOM) {
            out.discardLine();
            truncated = true;
            recorder.stopAccepting();
            out.text("#truncated").tab().millis(sinceInitNs / 1000).tab().integer(files.runLimit).endLine();
            return false;
        }
        out.endLine();
        return true;
    }

    private void finish() throws IOException {
        emitCounts();
        for (int id = 0; id < calls.length; id++) {
            if (calls[id] == 0) continue;
            out.text("#summary").tab().text(names[id]).tab().integer(calls[id]).tab().integer(changes[id]).tab();
            writeValue(lastKind[id], lastBits[id], lastText[id]);
            out.endLine();
        }
        out.text("#loop").tab().text(loop.source()).tab().integer(loopCount);
        if (loopCount > 0) {
            out.tab().millis(Math.round(loopSum / loopCount * 1000))
                    .tab().millis(Math.round(loopMin * 1000))
                    .tab().millis(Math.round(loopMax * 1000));
        }
        out.endLine();
        for (Map.Entry<String, long[]> e : failedLookups.entrySet()) {
            out.text("#lookupFailed").tab().integer(e.getValue()[0]).tab().text(e.getKey()).endLine();
        }
        out.text("#dropped").tab().integer(dropped).endLine();
        out.text("#faults").tab().integer(recorder.faults());
        Throwable first = recorder.firstFault();
        if (first != null) out.tab().text(String.valueOf(first));
        out.endLine();
        long bytes = out.written();
        out.text("#end").tab().millis((System.nanoTime() - recorder.t0) / 1000).tab().integer(entries).tab().integer(bytes).endLine();
        sync();
        out.close();
        TraceFiles.Opened o = opened;
        log.info("stop run=" + o.run + " file=" + o.file + " entries=" + entries + " bytes=" + out.written()
                + " dropped=" + dropped + " truncated=" + truncated
                + " syncMaxMs=" + (syncMaxNs < 0 ? "?" : String.valueOf((syncMaxNs + 999_999) / 1_000_000))
                + " opmode=" + header.opModeName);
    }

    private void writeValue(byte kind, long bits, String text) {
        if (kind == Recorder.NUM) out.number(Double.longBitsToDouble(bits));
        else if (kind == Recorder.BOOL) out.text(bits != 0 ? "true" : "false");
        else out.text(text);
    }

    private void grow(int nameCount) {
        if (nameCount <= calls.length) return;
        int n = Math.max(nameCount, calls.length * 2);
        lastKind = Arrays.copyOf(lastKind, n);
        lastBits = Arrays.copyOf(lastBits, n);
        lastText = Arrays.copyOf(lastText, n);
        calls = Arrays.copyOf(calls, n);
        changes = Arrays.copyOf(changes, n);
        secondCalls = Arrays.copyOf(secondCalls, n);
        touched = Arrays.copyOf(touched, n);
    }

    private static String lookupText(int call, Class<?> requested, String deviceName) {
        String how = call == Recorder.LOOKUP_TRY_GET ? "tryGet"
                : call == Recorder.LOOKUP_MAPPING_GET ? "mapping.get" : "get";
        String type = requested == null ? "HardwareDevice" : requested.getSimpleName();
        return how + " " + type + " \"" + deviceName + "\"";
    }
}
