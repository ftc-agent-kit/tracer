package org.ftcagentkit.tracer;

import android.content.Context;

import com.qualcomm.ftccommon.FtcEventLoop;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerNotifier;

import org.firstinspires.ftc.ftccommon.external.OnCreateEventLoop;
import org.firstinspires.ftc.robotcore.internal.system.AppUtil;

import java.io.File;
import java.util.function.Supplier;

/**
 * Attaches the Tracer when the Robot Controller creates its event loop. The SDK finds this method
 * by its annotation, so adding the library is the whole install.
 */
public final class TracerHook {
    private static final Object LOCK = new Object();
    // The SDK keeps listeners in a weak set; this strong reference keeps the session alive.
    private static Session session;
    private static OpModeManagerNotifier manager;

    private TracerHook() {
    }

    @OnCreateEventLoop
    public static void attach(Context context, FtcEventLoop eventLoop) {
        try {
            OpModeManagerImpl m = eventLoop.getOpModeManager();
            attach(m, m::getActiveOpModeName, folder(), LogSink.LOGCAT);
        } catch (Throwable t) {
            try {
                LogSink.LOGCAT.warn("not attached", t);
            } catch (Throwable ignored) {
                // Nothing is left to report to.
            }
        }
    }

    /** The Trace folder on the hub, {@code /sdcard/FIRST/tracer}. */
    static File folder() {
        return new File(AppUtil.FIRST_FOLDER, "tracer");
    }

    /** Whether a Robot Controller event loop has attached the Tracer since the app started. */
    static boolean attached() {
        synchronized (LOCK) {
            return session != null;
        }
    }

    /** Replaces the session of an earlier event loop with one on {@code m}, then says so in logcat. */
    static void attach(OpModeManagerNotifier m, Supplier<String> activeOpModeName, File folder, LogSink log) {
        synchronized (LOCK) {
            if (session != null) {
                if (manager != null) manager.unregisterListener(session);
                session.close();
            }
            TraceFiles files = new TraceFiles(folder, TraceFiles.DEFAULT_RUN_LIMIT, TraceFiles.DEFAULT_TOTAL_LIMIT);
            session = new Session(files, log, activeOpModeName);
            manager = m;
            m.registerListener(session);
        }
        log.info("attached folder=" + folder.getPath());
    }
}
