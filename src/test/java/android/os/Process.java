package android.os;

/** Desktop stand-in for the calls the SDK's ThreadPool makes. */
public class Process {
    public static int myTid() { return (int) Thread.currentThread().getId(); }
    public static int myPid() { return 1; }
    public static void setThreadPriority(int priority) { }
    public static void setThreadPriority(int tid, int priority) { }
}
