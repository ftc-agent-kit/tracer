package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.eventloop.opmode.OpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManager;
import com.qualcomm.robotcore.eventloop.opmode.OpModeRegistrar;

import org.firstinspires.ftc.robotcore.internal.opmode.OpModeMeta;
import org.junit.Test;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;

/**
 * The settings OpMode reaches the Driver Station through the SDK's OpMode scan. The scan itself
 * loads a native library, so this checks the two halves it joins: the method has the shape
 * {@code AnnotatedOpModeClassFilter.filterOpModeRegistrarMethods} accepts in SDK 12.0.0, and
 * calling it registers the OpMode.
 */
public class SettingsRegistrationTest {
    @Test public void theRegistrarHasTheShapeTheSdkScanCalls() throws Exception {
        Method m = TracerSettings.class.getDeclaredMethod("register", OpModeManager.class);
        assertTrue(m.isAnnotationPresent(OpModeRegistrar.class));
        assertEquals(Modifier.PUBLIC | Modifier.STATIC, m.getModifiers() & (Modifier.PUBLIC | Modifier.STATIC));
        assertTrue(Modifier.isPublic(TracerSettings.class.getModifiers()));
        TracerSettings.class.getConstructor();
    }

    @Test public void registeringListsTheSettingsOpModeAsATeleOpInItsOwnGroup() {
        List<OpModeMeta> metas = new ArrayList<>();
        List<Class<?>> classes = new ArrayList<>();
        TracerSettings.register(new OpModeManager() {
            @Override public void register(String name, Class<? extends OpMode> c) {
                throw new AssertionError("registered without metadata");
            }

            @Override public void register(OpModeMeta meta, Class<? extends OpMode> c) {
                metas.add(meta);
                classes.add(c);
            }

            @Override public void register(String name, OpMode instance) {
                throw new AssertionError("registered an instance");
            }

            @Override public void register(OpModeMeta meta, OpMode instance) {
                throw new AssertionError("registered an instance");
            }
        });

        assertEquals(1, metas.size());
        assertSame(TracerSettings.class, classes.get(0));
        assertEquals(TracerSettings.NAME, metas.get(0).name);
        assertEquals(TracerSettings.GROUP, metas.get(0).group);
        assertEquals(OpModeMeta.Flavor.TELEOP, metas.get(0).flavor);
    }
}
