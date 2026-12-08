package org.ftcagentkit.tracer;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads a Trace the way the README's grammar describes it, so the tests check the file an agent
 * reads rather than the Tracer's internals.
 */
final class TraceFile {
    static final class Entry {
        final double ms;
        final String name;
        final String value;

        Entry(double ms, String name, String value) {
            this.ms = ms;
            this.name = name;
            this.value = value;
        }

        @Override public String toString() {
            return ms + " " + name + "=" + value;
        }
    }

    static final class Summary {
        final long calls;
        final long changes;
        final String last;

        Summary(long calls, long changes, String last) {
            this.calls = calls;
            this.changes = changes;
            this.last = last;
        }
    }

    final File file;
    final List<String> lines;
    final Map<String, List<String>> header = new LinkedHashMap<>();
    final List<String[]> devices = new ArrayList<>();
    final List<Entry> entries = new ArrayList<>();
    /** second -> name -> calls */
    final Map<Long, Map<String, Long>> counts = new LinkedHashMap<>();
    final Map<String, Summary> summary = new LinkedHashMap<>();
    final Map<String, Long> lookupFailed = new LinkedHashMap<>();
    String[] loop;
    String[] truncated;
    long dropped = -1;
    long faults = -1;
    String[] end;

    private TraceFile(File file, List<String> lines) {
        this.file = file;
        this.lines = lines;
        for (String line : lines) {
            String[] f = line.split("\t", -1);
            if (!line.startsWith("#")) {
                if (f.length != 3) throw new AssertionError("entry without three fields: " + line);
                entries.add(new Entry(Double.parseDouble(f[0]), f[1], f[2]));
                continue;
            }
            switch (f[0]) {
                case "#device":
                    devices.add(new String[] {f[1], f[2], f[3]});
                    break;
                case "#count":
                    counts.computeIfAbsent(Long.parseLong(f[1]), k -> new LinkedHashMap<>()).put(f[2], Long.parseLong(f[3]));
                    break;
                case "#summary":
                    summary.put(f[1], new Summary(Long.parseLong(f[2]), Long.parseLong(f[3]), f[4]));
                    break;
                case "#lookupFailed":
                    lookupFailed.put(f[2], Long.parseLong(f[1]));
                    break;
                case "#loop":
                    loop = f;
                    break;
                case "#truncated":
                    truncated = f;
                    break;
                case "#dropped":
                    dropped = Long.parseLong(f[1]);
                    break;
                case "#faults":
                    faults = Long.parseLong(f[1]);
                    break;
                case "#end":
                    end = f;
                    break;
                default:
                    List<String> rest = new ArrayList<>();
                    for (int i = 1; i < f.length; i++) rest.add(f[i]);
                    header.put(f[0], rest);
            }
        }
    }

    static TraceFile read(File file) throws IOException {
        return new TraceFile(file, Files.readAllLines(file.toPath(), StandardCharsets.UTF_8));
    }

    String headerValue(String key) {
        List<String> v = header.get(key);
        return v == null ? null : String.join("\t", v);
    }

    List<Entry> entries(String name) {
        List<Entry> out = new ArrayList<>();
        for (Entry e : entries) if (e.name.equals(name)) out.add(e);
        return out;
    }

    List<String> values(String name) {
        List<String> out = new ArrayList<>();
        for (Entry e : entries) if (e.name.equals(name)) out.add(e.value);
        return out;
    }

    long countedCalls(String name) {
        long total = 0;
        for (Map<String, Long> second : counts.values()) total += second.getOrDefault(name, 0L);
        return total;
    }
}
