package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/** The Driver Station settings OpMode changes the saved mode and runs the self-test, untraced. */
public class SettingsTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Before public void clearLogcat() {
        android.util.Log.clearTracerLines();
    }

    private static boolean shown(Harness h, String text) {
        List<Map<String, String>> sent = h.sent();
        if (sent.isEmpty()) return false;
        for (Map.Entry<String, String> e : sent.get(sent.size() - 1).entrySet()) {
            if ((e.getKey() + e.getValue()).contains(text)) return true;
        }
        return false;
    }

    private static void press(Harness h, TracerSettings op, Runnable down, Runnable up, String thenShown)
            throws InterruptedException {
        down.run();
        Harness.await(op, () -> shown(h, thenShown));
        Thread.sleep(60);
        up.run();
        Thread.sleep(60);
    }

    @Test public void dpadMovesTheSavedModeOneStepAndStopsAtTheEnds() throws Exception {
        File dir = tmp.newFolder();
        Harness h = new Harness(dir);
        TracerSettings op = new TracerSettings(dir, () -> true);
        h.init(op);
        Harness.await(op, () -> shown(h, "Mode: FULL"));
        assertTrue(shown(h, "Tracer attached: yes"));

        press(h, op, () -> op.gamepad1.dpad_up = true, () -> op.gamepad1.dpad_up = false, "Mode: FULL");
        assertFalse("FULL is the top, so no file is written", TracerMode.file(dir).exists());

        press(h, op, () -> op.gamepad1.dpad_down = true, () -> op.gamepad1.dpad_down = false, "Mode: LOG_ONLY");
        assertSame(TracerMode.LOG_ONLY, TracerMode.read(dir, LogSink.LOGCAT));
        press(h, op, () -> op.gamepad1.dpad_down = true, () -> op.gamepad1.dpad_down = false, "Mode: OFF");
        press(h, op, () -> op.gamepad1.dpad_down = true, () -> op.gamepad1.dpad_down = false, "Mode: OFF");
        assertSame(TracerMode.OFF, TracerMode.read(dir, LogSink.LOGCAT));
        h.stop(op);

        assertNull("the settings OpMode is not traced", h.session.run());
        assertTrue(android.util.Log.tracerLines().isEmpty());
    }

    @Test public void xRunsTheSelfTestAndShowsItsResult() throws Exception {
        File dir = tmp.newFolder();
        Harness h = new Harness(dir);
        TracerSettings op = new TracerSettings(dir, () -> false);
        h.init(op);
        Harness.await(op, () -> shown(h, "Press X"));
        assertTrue(shown(h, "Tracer attached: NO"));
        op.gamepad1.x = true;
        Harness.await(op, () -> shown(h, "Folder writable: yes"));
        op.gamepad1.x = false;
        assertTrue(shown(h, "Newest Trace: none"));
        h.stop(op);
    }

    private static void writeTrace(File dir, String name, String text) throws Exception {
        try (FileOutputStream out = new FileOutputStream(new File(dir, name))) {
            out.write(text.getBytes(StandardCharsets.UTF_8));
        }
    }

    @Test public void selfTestFindsTheNewestTraceByRunNumberAndChecksItsEndLine() throws Exception {
        File dir = tmp.newFolder();
        writeTrace(dir, "00009-Old.txt", "#tracer\t2\n#end\tok\n");
        writeTrace(dir, "00010-Crashed.txt", "#tracer\t2\n12.0\tdev:x\t1\n");
        writeTrace(dir, "notes.txt", "not a Trace");

        SelfTest t = SelfTest.run(dir);

        assertNull(t.folderProblem);
        assertEquals(2, t.traces);
        assertEquals("00010-Crashed.txt", t.newestTrace);
        assertFalse(t.newestComplete);
        assertTrue("the record cost is measured: " + t.recordNs, t.recordNs > 0 && t.recordNs < 100_000);
        assertFalse("the probe file is removed", new File(dir, SelfTest.PROBE_FILE).exists());

        writeTrace(dir, "00011-Done.txt", "#tracer\t2\n12.0\tdev:x\t1\n#end\tok\n");
        SelfTest again = SelfTest.run(dir);
        assertEquals("00011-Done.txt", again.newestTrace);
        assertTrue(again.newestComplete);
    }

    @Test public void selfTestReportsAFolderItCannotWrite() throws Exception {
        File notADir = tmp.newFile("in-the-way");
        SelfTest t = SelfTest.run(notADir);
        assertTrue(t.lines().get(0), t.lines().get(0).startsWith("Folder writable: NO"));
    }
}
