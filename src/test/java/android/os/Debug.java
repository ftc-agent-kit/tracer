package android.os;

/** Desktop stand-in: no debugger is ever attached. */
public final class Debug {
    private Debug() {
    }

    public static boolean isDebuggerConnected() { return false; }
}
