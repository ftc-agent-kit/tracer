package android.util;

import java.util.ArrayList;
import java.util.List;

/**
 * Desktop stand-in for Android's logcat API. The stub android.jar throws on every call, so the
 * test classpath puts this class first. Lines logged under the tag Tracer are kept for assertions.
 */
public final class Log {
    public static final int VERBOSE = 2;
    public static final int DEBUG = 3;
    public static final int INFO = 4;
    public static final int WARN = 5;
    public static final int ERROR = 6;
    public static final int ASSERT = 7;

    private static final List<String> TRACER_LINES = new ArrayList<>();

    private Log() {
    }

    public static synchronized List<String> tracerLines() {
        return new ArrayList<>(TRACER_LINES);
    }

    public static synchronized void clearTracerLines() {
        TRACER_LINES.clear();
    }

    public static int println(int priority, String tag, String msg) {
        if ("Tracer".equals(tag)) {
            synchronized (Log.class) {
                TRACER_LINES.add(msg);
            }
        }
        if (priority >= WARN || "Tracer".equals(tag)) System.err.println(tag + ": " + msg);
        return 0;
    }

    public static int v(String tag, String msg) { return println(VERBOSE, tag, msg); }
    public static int v(String tag, String msg, Throwable tr) { return println(VERBOSE, tag, msg + '\n' + getStackTraceString(tr)); }
    public static int d(String tag, String msg) { return println(DEBUG, tag, msg); }
    public static int d(String tag, String msg, Throwable tr) { return println(DEBUG, tag, msg + '\n' + getStackTraceString(tr)); }
    public static int i(String tag, String msg) { return println(INFO, tag, msg); }
    public static int i(String tag, String msg, Throwable tr) { return println(INFO, tag, msg + '\n' + getStackTraceString(tr)); }
    public static int w(String tag, String msg) { return println(WARN, tag, msg); }
    public static int w(String tag, String msg, Throwable tr) { return println(WARN, tag, msg + '\n' + getStackTraceString(tr)); }
    public static int w(String tag, Throwable tr) { return println(WARN, tag, getStackTraceString(tr)); }
    public static int e(String tag, String msg) { return println(ERROR, tag, msg); }
    public static int e(String tag, String msg, Throwable tr) { return println(ERROR, tag, msg + '\n' + getStackTraceString(tr)); }
    public static boolean isLoggable(String tag, int level) { return true; }

    public static String getStackTraceString(Throwable tr) {
        if (tr == null) return "";
        java.io.StringWriter sw = new java.io.StringWriter();
        tr.printStackTrace(new java.io.PrintWriter(sw));
        return sw.toString();
    }
}
