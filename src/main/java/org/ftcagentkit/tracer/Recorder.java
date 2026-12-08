package org.ftcagentkit.tracer;

import java.util.concurrent.atomic.AtomicLong;

/**
 * The loop-thread side of one run. A record is one row in a {@link Batch}: time, name id, kind,
 * a number slot and two reference slots. Every record call takes the lock once, reads the clock
 * inside it so rows are in time order, and writes into preallocated arrays. A row holds only
 * values that cannot change after the call, so a telemetry object or format is turned into text
 * here, on the caller's thread, and team code never runs on the writer thread. Only that text
 * and the first sight of a new name allocate. The writer thread swaps the full batch for an
 * empty one and does the filtering and all file access.
 */
final class Recorder {
    static final byte NUM = 1;
    static final byte BOOL = 2;
    static final byte TEXT = 3;
    /** The number slot holds a char. */
    static final byte CHAR = 4;
    /** Slot a holds the requested class (or null), slot b the name, the number slot the call. */
    static final byte LOOKUP = 6;

    static final int LOOKUP_GET = 0;
    static final int LOOKUP_TRY_GET = 1;
    static final int LOOKUP_MAPPING_GET = 2;

    static final String DEVICE = "dev:";
    static final String TELEMETRY = "tel:";
    static final String LINE = "line:";
    static final String LOG = "log:";
    static final String RUN = "run:";

    static final String INIT = "init";
    static final String START = "start";
    static final String STOP = "stop";

    final long t0;
    final int lifecycle;
    final int loopMs;
    final int lookupFailed;
    final int nameOverflow;

    private final int maxNames;
    private final Object lock = new Object();
    private String[] names = new String[256];
    private int nameCount;
    private final NameTable fixedNames = new NameTable();
    private final NameTable telemetryNames = new NameTable();
    private final NameTable logNames = new NameTable();
    private int[] lineIds = new int[0];
    private Batch active;
    private long dropped;
    private volatile boolean accepting = true;
    private final AtomicLong faults = new AtomicLong();
    private volatile Throwable firstFault;

    Recorder(int batchCapacity, int maxNames) {
        this.t0 = System.nanoTime();
        this.maxNames = maxNames;
        this.active = new Batch(batchCapacity);
        this.lifecycle = fixedName(RUN + "lifecycle");
        this.loopMs = fixedName(RUN + "loopMs");
        this.lookupFailed = fixedName(RUN + "lookupFailed");
        this.nameOverflow = fixedName(RUN + "nameOverflow");
    }

    /** Registers a name whose id the caller keeps, such as one device method. */
    int fixedName(String fullName) {
        synchronized (lock) {
            int id = fixedNames.find(fullName);
            if (id >= 0) return id;
            id = newNameLocked(fullName);
            if (id != nameOverflow) fixedNames.put(fullName, id);
            return id;
        }
    }

    void num(int id, double value) {
        try {
            synchronized (lock) {
                appendLocked(id, NUM, value, null, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void bool(int id, boolean value) {
        try {
            synchronized (lock) {
                appendLocked(id, BOOL, value ? 1 : 0, null, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void text(int id, String value) {
        try {
            synchronized (lock) {
                appendLocked(id, TEXT, 0, value, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void telemetry(String caption, Object value) {
        // Skips the team's toString() once nothing more will be recorded.
        if (!accepting) return;
        try {
            byte kind;
            double num = 0;
            Object ref = null;
            if (value instanceof Double || value instanceof Float || value instanceof Integer
                    || value instanceof Long || value instanceof Short || value instanceof Byte) {
                kind = NUM;
                num = ((Number) value).doubleValue();
            } else if (value instanceof Boolean) {
                kind = BOOL;
                num = ((Boolean) value) ? 1 : 0;
            } else if (value instanceof Character) {
                kind = CHAR;
                num = (Character) value;
            } else {
                kind = TEXT;
                ref = describe(value);
            }
            synchronized (lock) {
                appendLocked(dynamicIdLocked(telemetryNames, TELEMETRY, caption), kind, num, ref, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void telemetryFormat(String caption, String format, Object[] args) {
        if (!accepting) return;
        try {
            String text = format(format, args);
            synchronized (lock) {
                appendLocked(dynamicIdLocked(telemetryNames, TELEMETRY, caption), TEXT, 0, text, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    /** {@code position} counts addLine calls since the last update, clear or clearAll, from 1. */
    void telemetryLine(int position, String text) {
        try {
            synchronized (lock) {
                appendLocked(lineIdLocked(position), TEXT, 0, text, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void log(String name, double value) {
        try {
            synchronized (lock) {
                appendLocked(dynamicIdLocked(logNames, LOG, name), NUM, value, null, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void log(String name, boolean value) {
        try {
            synchronized (lock) {
                appendLocked(dynamicIdLocked(logNames, LOG, name), BOOL, value ? 1 : 0, null, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void log(String name, String value) {
        try {
            synchronized (lock) {
                appendLocked(dynamicIdLocked(logNames, LOG, name), TEXT, 0, value, null);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    void lookupFailed(int call, Class<?> requested, String deviceName) {
        try {
            synchronized (lock) {
                appendLocked(lookupFailed, LOOKUP, call, requested, deviceName);
            }
        } catch (Throwable t) {
            fault(t);
        }
    }

    /** Hands the filled batch to the writer and makes {@code empty} the one being filled. */
    Batch swap(Batch empty) {
        synchronized (lock) {
            Batch full = active;
            active = empty;
            full.names = names;
            full.nameCount = nameCount;
            full.dropped = dropped;
            full.swapNs = System.nanoTime();
            return full;
        }
    }

    /** After this, record calls make no text and record nothing. */
    void stopAccepting() {
        accepting = false;
    }

    void fault(Throwable t) {
        if (faults.getAndIncrement() == 0) firstFault = t;
    }

    long faults() {
        return faults.get();
    }

    Throwable firstFault() {
        return firstFault;
    }

    /**
     * The text the SDK shows for {@code addData(caption, value)}. A String or a default enum comes
     * back as itself, with nothing allocated.
     */
    private static String describe(Object value) {
        try {
            return String.valueOf(value);
        } catch (Throwable t) {
            return "<toString failed: " + t.getClass().getSimpleName() + ">";
        }
    }

    private static String format(String format, Object[] args) {
        try {
            return String.format(format, args);
        } catch (Throwable t) {
            return "<format failed: " + t.getClass().getSimpleName() + ">";
        }
    }

    private void appendLocked(int id, byte kind, double num, Object a, Object b) {
        if (!accepting) return;
        Batch batch = active;
        int i = batch.size;
        if (i == batch.ns.length) {
            dropped++;
            return;
        }
        batch.ns[i] = System.nanoTime();
        batch.id[i] = id;
        batch.kind[i] = kind;
        batch.num[i] = num;
        batch.a[i] = a;
        batch.b[i] = b;
        batch.size = i + 1;
    }

    private int dynamicIdLocked(NameTable table, String prefix, String raw) {
        if (raw == null) raw = "null";
        int id = table.find(raw);
        if (id >= 0) return id;
        id = newNameLocked(prefix + raw);
        if (id != nameOverflow) table.put(raw, id);
        return id;
    }

    private int lineIdLocked(int position) {
        if (position >= lineIds.length) {
            int[] grown = new int[Math.max(position + 1, lineIds.length * 2)];
            System.arraycopy(lineIds, 0, grown, 0, lineIds.length);
            java.util.Arrays.fill(grown, lineIds.length, grown.length, -1);
            lineIds = grown;
        }
        if (lineIds[position] < 0) lineIds[position] = newNameLocked(LINE + position);
        return lineIds[position];
    }

    private int newNameLocked(String fullName) {
        if (nameCount >= maxNames) return nameOverflow;
        if (nameCount == names.length) {
            String[] grown = new String[names.length * 2];
            System.arraycopy(names, 0, grown, 0, nameCount);
            names = grown;
        }
        names[nameCount] = fullName;
        return nameCount++;
    }

    /** Parallel arrays, one row per record. Filled under the lock, then read by the writer alone. */
    static final class Batch {
        final long[] ns;
        final int[] id;
        final byte[] kind;
        final double[] num;
        final Object[] a;
        final Object[] b;
        int size;
        String[] names;
        int nameCount;
        long dropped;
        long swapNs;

        Batch(int capacity) {
            ns = new long[capacity];
            id = new int[capacity];
            kind = new byte[capacity];
            num = new double[capacity];
            a = new Object[capacity];
            b = new Object[capacity];
        }

        void clear() {
            java.util.Arrays.fill(a, 0, size, null);
            java.util.Arrays.fill(b, 0, size, null);
            size = 0;
        }
    }
}
