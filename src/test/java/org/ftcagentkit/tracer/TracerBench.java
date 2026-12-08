package org.ftcagentkit.tracer;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.hardware.DcMotorEx;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Desktop-only cost of recording, on the calling (loop) thread. Calls run in bursts sized like a
 * busy loop, with a pause between bursts so the writer drains and nothing is dropped. Every side
 * runs in every round, in turn, so machine noise reaches all sides alike.
 *
 * <p>Usage: {@code ./gradlew bench}; writes {@code bench/results.txt}.
 */
public final class TracerBench {
    static final int ROUNDS = 5;
    static final int BURSTS = 20;
    static final int CALLS_PER_BURST = 3000;
    static final long PAUSE_MS = 30;

    interface Side {
        void call(int i);
    }

    static final class IdleOpMode extends OpMode {
        @Override public void init() {
        }

        @Override public void loop() {
            try {
                Thread.sleep(5);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public static void main(String[] args) throws Exception {
        // The SDK's OpMode thread is not a daemon; a failed run must not leave the JVM up.
        int status = 0;
        try {
            run(args);
        } catch (Throwable t) {
            t.printStackTrace();
            status = 1;
        }
        System.exit(status);
    }

    private static void run(String[] args) throws Exception {
        File out = new File(args.length > 0 ? args[0] : "bench/results.txt");
        com.sun.management.ThreadMXBean threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long self = Thread.currentThread().getId();
        File dir = Files.createTempDirectory("tracer-bench").toFile();

        Map<String, Side> detached = new LinkedHashMap<>();
        detached.put("Tracer.log(name, double), nothing attached", i -> Tracer.log("bench", i));
        Map<String, double[]> detachedNs = measure(detached, threads, self, new LinkedHashMap<>());

        Harness h = new Harness(dir, 1L << 30, 1L << 31, true);
        IdleOpMode op = new IdleOpMode();
        h.init(op);
        h.start(op);
        h.hub.logCalls = false;
        Run run = Run.current;
        Recorder rec = run.recorder;
        int direct = rec.fixedName("dev:bench.direct");
        DcMotorEx plain = h.configured.get(DcMotorEx.class, "shooter");
        DcMotorEx traced = op.hardwareMap.get(DcMotorEx.class, "intake");
        if (!(traced instanceof TracedMotor) || plain instanceof TracedMotor) throw new AssertionError("wrong motors");

        Map<String, Side> sides = new LinkedHashMap<>();
        sides.put("DcMotorImplEx.setPower, no Tracer (baseline)", i -> plain.setPower(i * 1e-6));
        sides.put("TracedMotor.setPower", i -> traced.setPower(i * 1e-6));
        sides.put("Recorder.num alone (the record a command adds)", i -> rec.num(direct, i * 1e-6));
        sides.put("Tracer.log(name, double)", i -> Tracer.log("number", i * 1e-6));
        sides.put("Tracer.log(name, boolean)", i -> Tracer.log("flag", (i & 1) == 0));
        sides.put("Tracer.log(name, String)", i -> Tracer.log("text", (i & 1) == 0 ? "DRIVE" : "SCORE"));
        // The caller boxes the arguments with or without the Tracer, so they are made before timing.
        Object[][] oneArg = new Object[CALLS_PER_BURST][];
        Object[][] threeArgs = new Object[CALLS_PER_BURST][];
        for (int i = 0; i < CALLS_PER_BURST; i++) {
            oneArg[i] = new Object[] {i * 0.01};
            threeArgs[i] = new Object[] {i * 0.01f, i * 0.02f, i * 0.03f};
        }
        sides.put("addData \"%.2f\" 1 double, Tracer's part", i -> rec.telemetryFormat("format1", "%.2f", oneArg[i]));
        sides.put("addData \"%.2f %.2f %.2f\" 3 floats, Tracer's part",
                i -> rec.telemetryFormat("format3", "%.2f %.2f %.2f", threeArgs[i]));

        Thread writer = null;
        for (Thread t : Thread.getAllStackTraces().keySet()) if (t.getName().equals("Tracer-writer")) writer = t;
        if (writer == null) throw new AssertionError("no writer thread");
        long writerCpu0 = threads.getThreadCpuTime(writer.getId());
        Map<String, Long> allocated = new LinkedHashMap<>();
        Map<String, double[]> ns = measure(sides, threads, self, allocated);
        long writerCpu = threads.getThreadCpuTime(writer.getId()) - writerCpu0;

        h.stop(op);
        TraceFile t = h.trace();

        long expectedPerSide = (long) (ROUNDS + 1) * BURSTS * CALLS_PER_BURST;
        String[] traceNames = {"dev:intake.setPower", "dev:bench.direct", "log:number", "log:flag", "log:text",
                "tel:format1", "tel:format3"};
        long recorded = 0;
        StringBuilder work = new StringBuilder();
        for (String name : traceNames) {
            TraceFile.Summary s = t.summary.get(name);
            long calls = s == null ? -1 : s.calls;
            recorded += Math.max(0, calls);
            work.append(String.format(Locale.US, "  %-22s calls in Trace summary %d, expected %d%s%n",
                    name, calls, expectedPerSide, calls == expectedPerSide ? "" : "  MISMATCH"));
        }

        File parent = out.getAbsoluteFile().getParentFile();
        if (!parent.isDirectory() && !parent.mkdirs()) throw new IOException("cannot create " + parent);
        try (PrintStream p = new PrintStream(out, "UTF-8")) {
            p.println("Tracer desktop benchmark. Not a Control Hub measurement.");
            p.println("java " + System.getProperty("java.version") + " " + System.getProperty("java.vm.name")
                    + ", " + System.getProperty("os.name") + " " + System.getProperty("os.arch")
                    + ", " + Runtime.getRuntime().availableProcessors() + " cores");
            p.println("load average at start " + String.format(Locale.US, "%.2f",
                    ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage()));
            p.println(String.format(Locale.US, "%d timed rounds after 1 warmup round; each round runs every side in turn,"
                    + " %d bursts of %d calls, %d ms pause between bursts", ROUNDS, BURSTS, CALLS_PER_BURST, PAUSE_MS));
            p.println("values change on every call, so every record is a change the writer must write");
            p.println();
            p.println("ns per call on the calling thread: median of round means [min .. max]; bytes allocated per call");
            print(p, detachedNs, new LinkedHashMap<>());
            print(p, ns, allocated);
            double base = median(ns.get("DcMotorImplEx.setPower, no Tracer (baseline)"));
            double tracedNs = median(ns.get("TracedMotor.setPower"));
            p.println(String.format(Locale.US, "TracedMotor.setPower minus baseline: %.1f ns per command", tracedNs - base));
            p.println();
            p.println(String.format(Locale.US, "writer thread CPU: %.1f ns per record (%d records, %.1f ms CPU, includes file writes)",
                    writerCpu / (double) recorded, recorded, writerCpu / 1e6));
            p.println();
            p.println("did the work happen:");
            p.print(work);
            p.println("  dropped " + t.dropped + ", faults " + t.faults + ", truncated " + (t.truncated != null)
                    + ", Trace bytes " + t.file.length());
        }
        deleteAll(dir);
        System.out.print(new String(Files.readAllBytes(out.toPath()), StandardCharsets.UTF_8));
    }

    private static Map<String, double[]> measure(Map<String, Side> sides, com.sun.management.ThreadMXBean threads,
                                                 long self, Map<String, Long> allocated) throws InterruptedException {
        Map<String, double[]> perRound = new LinkedHashMap<>();
        for (String name : sides.keySet()) perRound.put(name, new double[ROUNDS]);
        for (int round = -1; round < ROUNDS; round++) {
            for (Map.Entry<String, Side> e : sides.entrySet()) {
                Side side = e.getValue();
                long elapsed = 0;
                long bytes0 = threads.getThreadAllocatedBytes(self);
                for (int b = 0; b < BURSTS; b++) {
                    long t0 = System.nanoTime();
                    for (int i = 0; i < CALLS_PER_BURST; i++) side.call(i);
                    elapsed += System.nanoTime() - t0;
                    Thread.sleep(PAUSE_MS);
                }
                long bytes = threads.getThreadAllocatedBytes(self) - bytes0;
                if (round < 0) continue;
                perRound.get(e.getKey())[round] = elapsed / (double) (BURSTS * CALLS_PER_BURST);
                allocated.merge(e.getKey(), bytes, Long::sum);
            }
        }
        return perRound;
    }

    private static void print(PrintStream p, Map<String, double[]> ns, Map<String, Long> allocated) {
        for (Map.Entry<String, double[]> e : ns.entrySet()) {
            double[] v = e.getValue().clone();
            Arrays.sort(v);
            Long bytes = allocated.get(e.getKey());
            String alloc = bytes == null ? "" : String.format(Locale.US, "  %.3f B/call",
                    bytes / (double) ((long) ROUNDS * BURSTS * CALLS_PER_BURST));
            p.println(String.format(Locale.US, "  %-48s %7.1f ns  [%.1f .. %.1f]%s",
                    e.getKey(), median(e.getValue()), v[0], v[v.length - 1], alloc));
        }
    }

    private static double median(double[] values) {
        double[] v = values.clone();
        Arrays.sort(v);
        return v.length % 2 == 1 ? v[v.length / 2] : (v[v.length / 2 - 1] + v[v.length / 2]) / 2;
    }

    private static void deleteAll(File f) {
        File[] children = f.listFiles();
        if (children != null) for (File c : children) deleteAll(c);
        if (!f.delete()) f.deleteOnExit();
    }
}
