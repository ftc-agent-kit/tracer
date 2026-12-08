package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** Tracer.log for numbers, booleans and text, and the public calls with nothing attached. */
public class TeamEventTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void publicCallsDoNothingWithNothingAttached() {
        assertNull(Run.current);
        Tracer.log("heading", 1.5);
        Tracer.log("aligned", true);
        Tracer.log("state", "SCORE");
        Tracer.log(null, (String) null);
        Tracer.loopStart();
        assertNull(Run.current);
    }

    static final class Events extends OpMode {
        final AtomicInteger loops = new AtomicInteger();

        @Override public void init() {
            Tracer.log("state", "INIT");
        }

        @Override public void loop() {
            int n = loops.getAndIncrement();
            Tracer.log("heading", n < 5 ? 90.0 : 92.25);
            Tracer.log("aligned", n >= 5);
            Tracer.log("state", n < 5 ? "DRIVE" : "SCORE\tnow\nplease");
            Tracer.log("count", n);
            Tracer.log("nan", Double.NaN);
            Tracer.log("nullText", null);
            Tracer.log(null, 1);
        }
    }

    @Test public void recordsAllThreeValueTypes() throws Exception {
        Harness h = new Harness(tmp.getRoot());
        Events op = new Events();
        h.init(op);
        h.start(op);
        Harness.await(op, () -> op.loops.get() >= 20);
        h.stop(op);
        TraceFile t = h.trace();
        int loops = op.loops.get();

        assertEquals(Arrays.asList("90", "92.25"), t.values("log:heading"));
        assertEquals(Arrays.asList("false", "true"), t.values("log:aligned"));
        assertEquals(Arrays.asList("INIT", "DRIVE", "SCORE now please"), t.values("log:state"));
        assertEquals(loops, t.values("log:count").size());
        assertEquals(loops, t.summary.get("log:count").calls);
        assertEquals(Arrays.asList("NaN"), t.values("log:nan"));
        assertEquals(loops, t.summary.get("log:nan").calls);
        assertEquals(Arrays.asList("null"), t.values("log:nullText"));
        assertEquals(Arrays.asList("1"), t.values("log:null"));
        assertEquals(0, t.faults);
    }
}
