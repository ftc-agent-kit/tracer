package android.os;

/** Desktop stand-in for the calls the SDK's ThreadPool and the Tracer's writer make. */
public class Process {
    /** Thread name to the priority it last set on itself. */
    public static final java.util.Map<String, Integer> PRIORITIES = new java.util.concurrent.ConcurrentHashMap<>();

    public static int myTid() { return (int) Thread.currentThread().getId(); }
    public static int myPid() { return 1; }
    public static void setThreadPriority(int priority) { PRIORITIES.put(Thread.currentThread().getName(), priority); }
    public static void setThreadPriority(int tid, int priority) { }
}
