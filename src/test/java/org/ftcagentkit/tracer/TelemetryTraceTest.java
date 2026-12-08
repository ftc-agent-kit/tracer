package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.acmerobotics.dashboard.telemetry.MultipleTelemetry;
import com.qualcomm.robotcore.eventloop.opmode.OpMode;

import org.firstinspires.ftc.robotcore.external.Telemetry;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/** Captions reach the Trace through FTC Dashboard's MultipleTelemetry, and the Driver Station sees no difference. */
public class TelemetryTraceTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    /** The pattern from FTC Dashboard's docs: reassign telemetry in init, call update yourself. */
    static final class DashboardTeleOp extends OpMode {
        final AtomicInteger loops = new AtomicInteger();
        final List<String> dashboardCaptions = new ArrayList<>();

        @Override public void init() {
            Telemetry dashboard = (Telemetry) Proxy.newProxyInstance(Telemetry.class.getClassLoader(),
                    new Class<?>[] {Telemetry.class}, (proxy, method, args) -> {
                        if (method.getName().equals("addData")) {
                            synchronized (dashboardCaptions) {
                                dashboardCaptions.add((String) args[0]);
                            }
                        }
                        Class<?> r = method.getReturnType();
                        return r == boolean.class ? Boolean.FALSE : r == int.class ? 0 : null;
                    });
            telemetry = new MultipleTelemetry(telemetry, dashboard);
            telemetry.setMsTransmissionInterval(0);
            telemetry.addData("status", "initialized");
            telemetry.update();
        }

        @Override public void init_loop() {
            telemetry.addData("status", "waiting");
        }

        @Override public void loop() {
            int n = loops.getAndIncrement();
            String phase = n < 10 ? "first" : "second";
            telemetry.addData("phase", phase);
            telemetry.addData("target", "%.1f rpm", n < 10 ? 3000.0 : 4500.0);
            telemetry.addData("count", n < 10 ? 1 : 2);
            telemetry.addLine("line " + phase);
            telemetry.addLine("tail");
            telemetry.update();
            try {
                Thread.sleep(2);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static List<Map<String, String>> runOnce(Harness h, DashboardTeleOp op) throws Exception {
        h.init(op);
        Thread.sleep(60);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 40);
        h.stop(op);
        return collapse(h.sent());
    }

    @Test public void recordsCaptionsThroughMultipleTelemetry() throws Exception {
        Harness h = new Harness(tmp.newFolder());
        DashboardTeleOp op = new DashboardTeleOp();
        runOnce(h, op);
        TraceFile t = h.trace();

        assertEquals(Arrays.asList("initialized", "waiting"), t.values("tel:status"));
        assertEquals(Arrays.asList("first", "second"), t.values("tel:phase"));
        assertEquals(Arrays.asList("3000.0 rpm", "4500.0 rpm"), t.values("tel:target"));
        assertEquals(Arrays.asList("1", "2"), t.values("tel:count"));
        assertEquals(Arrays.asList("line first", "line second"), t.values("line:1"));
        assertEquals(Arrays.asList("tail"), t.values("line:2"));
        assertEquals(t.summary.get("tel:phase").calls, t.summary.get("line:2").calls);
        assertTrue("the dashboard side still gets every caption", op.dashboardCaptions.contains("phase"));

        assertEquals("OpMode.time", t.loop[1]);
        long loops = op.loops.get();
        long samples = Long.parseLong(t.loop[2]);
        assertTrue("team update() and the SDK's update() count as one loop: " + samples + " of " + loops,
                samples >= loops - 3 && samples <= loops);
        assertEquals(0, t.faults);
    }

    @Test public void driverStationReceivesTheSameTelemetry() throws Exception {
        Harness plain = new Harness(tmp.newFolder(), TraceFiles.DEFAULT_RUN_LIMIT, TraceFiles.DEFAULT_TOTAL_LIMIT, false);
        List<Map<String, String>> without = runOnce(plain, new DashboardTeleOp());
        Harness traced = new Harness(tmp.newFolder());
        List<Map<String, String>> with = runOnce(traced, new DashboardTeleOp());
        traced.trace();

        assertTrue("several distinct messages: " + without, without.size() >= 3);
        assertEquals(without, with);
    }

    /** Drops repeats in a row, so the comparison does not depend on how many loops ran. */
    private static List<Map<String, String>> collapse(List<Map<String, String>> sent) {
        List<Map<String, String>> out = new ArrayList<>();
        for (Map<String, String> m : sent) {
            if (m.isEmpty()) continue;
            if (out.isEmpty() || !out.get(out.size() - 1).equals(m)) out.add(m);
        }
        return out;
    }
}
