package org.ftcagentkit.tracer;

/** Where the Tracer's own lifecycle lines go. On the hub this is logcat with the tag Tracer. */
interface LogSink {
    void info(String message);

    void warn(String message, Throwable t);

    LogSink LOGCAT = new LogSink() {
        @Override public void info(String message) {
            android.util.Log.i("Tracer", message);
        }

        @Override public void warn(String message, Throwable t) {
            android.util.Log.w("Tracer", message, t);
        }
    };
}
