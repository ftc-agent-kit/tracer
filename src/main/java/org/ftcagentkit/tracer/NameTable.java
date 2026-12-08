package org.ftcagentkit.tracer;

/**
 * Open-addressing map from a raw name (a telemetry caption or a Team Event name) to its id.
 * Callers usually pass the same string literal every loop, so the reference check settles
 * most lookups before {@code equals} runs. Not thread-safe; {@link Recorder} guards it.
 */
final class NameTable {
    private String[] keys = new String[64];
    private int[] ids = new int[64];
    private int size;

    /** Returns the id stored for {@code key}, or -1. */
    int find(String key) {
        int mask = keys.length - 1;
        for (int i = spread(key.hashCode()) & mask; ; i = (i + 1) & mask) {
            String k = keys[i];
            if (k == null) return -1;
            if (k == key || k.equals(key)) return ids[i];
        }
    }

    void put(String key, int id) {
        if ((size + 1) * 2 > keys.length) grow();
        insert(keys, ids, key, id);
        size++;
    }

    private void grow() {
        String[] newKeys = new String[keys.length * 2];
        int[] newIds = new int[keys.length * 2];
        for (int i = 0; i < keys.length; i++) {
            if (keys[i] != null) insert(newKeys, newIds, keys[i], ids[i]);
        }
        keys = newKeys;
        ids = newIds;
    }

    private static void insert(String[] keys, int[] ids, String key, int id) {
        int mask = keys.length - 1;
        int i = spread(key.hashCode()) & mask;
        while (keys[i] != null) i = (i + 1) & mask;
        keys[i] = key;
        ids[i] = id;
    }

    private static int spread(int h) {
        return h ^ (h >>> 16);
    }
}
