package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;

import org.firstinspires.ftc.ftccommon.internal.AnnotatedHooksClassFilter;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** The SDK's own hook scanner finds the Tracer's hook, and logcat tells an attach from a failed one. */
public class TracerHookTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test public void sdkScannerFindsAndCallsTheHook() {
        android.util.Log.clearTracerLines();
        AnnotatedHooksClassFilter filter = AnnotatedHooksClassFilter.getInstance();
        filter.filterAllClassesStart();
        filter.filterClass(TracerHook.class);

        // No event loop on the desktop, so attach fails; the SDK must still see it as called and returned.
        filter.callOnCreateEventLoopMethods(null, null);

        List<String> lines = android.util.Log.tracerLines();
        assertEquals(1, lines.size());
        assertTrue(lines.get(0), lines.get(0).startsWith("not attached\njava.lang.NullPointerException"));
    }

    static final class Manager implements OpModeManagerNotifier {
        final List<String> calls = new ArrayList<>();
        Notifications listener;

        @Override public OpMode registerListener(Notifications listener) {
            calls.add("register");
            this.listener = listener;
            return null;
        }

        @Override public void unregisterListener(Notifications listener) {
            calls.add("unregister");
        }
    }

    @Test public void eachAttachRegistersOneListenerAndNamesTheFolder() throws Exception {
        android.util.Log.clearTracerLines();
        File folder = new File(tmp.getRoot(), "tracer");
        Manager first = new Manager();
        Manager second = new Manager();

        TracerHook.attach(first, () -> "Test OpMode", folder, LogSink.LOGCAT);
        TracerHook.attach(second, () -> "Test OpMode", folder, LogSink.LOGCAT);

        assertEquals(Arrays.asList("register", "unregister"), first.calls);
        assertEquals(Arrays.asList("register"), second.calls);
        String attached = "attached folder=" + folder.getPath();
        assertEquals(Arrays.asList(attached, attached), android.util.Log.tracerLines());
    }
}
