package org.ftcagentkit.tracer;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The on-hub folder of Trace files: picks the next run number, names the file and deletes the
 * oldest Traces so a new run always has room under the total limit.
 */
final class TraceFiles {
    static final long DEFAULT_RUN_LIMIT = 64L << 20;
    static final long DEFAULT_TOTAL_LIMIT = 512L << 20;

    private static final Pattern TRACE_NAME = Pattern.compile("(\\d{5,})-.*\\.txt");

    final File dir;
    final long runLimit;
    final long totalLimit;

    TraceFiles(File dir, long runLimit, long totalLimit) {
        this.dir = dir;
        this.runLimit = runLimit;
        this.totalLimit = totalLimit;
    }

    static final class Opened {
        final int run;
        final File file;

        Opened(int run, File file) {
            this.run = run;
            this.file = file;
        }
    }

    /** Deletes old Traces, then names a new one. The file itself is created by the caller. */
    Opened next(String opModeName, long wallMillis) {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IllegalStateException("cannot create " + dir);
        }
        List<Existing> traces = existing();
        int run = traces.isEmpty() ? 1 : traces.get(traces.size() - 1).run + 1;
        long total = 0;
        for (Existing t : traces) total += t.bytes;
        for (Existing t : traces) {
            if (total <= totalLimit - runLimit) break;
            if (t.file.delete()) total -= t.bytes;
        }
        String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(wallMillis));
        String name = String.format(Locale.US, "%05d-%s-%s.txt", run, safeName(opModeName), stamp);
        return new Opened(run, new File(dir, name));
    }

    static String safeName(String opModeName) {
        String s = opModeName == null ? "" : opModeName.replaceAll("[^A-Za-z0-9_]", "_");
        if (s.length() > 40) s = s.substring(0, 40);
        return s.isEmpty() ? "_" : s;
    }

    private List<Existing> existing() {
        List<Existing> out = new ArrayList<>();
        File[] files = dir.listFiles();
        if (files == null) return out;
        for (File f : files) {
            Matcher m = TRACE_NAME.matcher(f.getName());
            if (f.isFile() && m.matches()) {
                try {
                    out.add(new Existing(Integer.parseInt(m.group(1)), f, f.length()));
                } catch (NumberFormatException ignored) {
                    // A run number past int range is not one the Tracer wrote.
                }
            }
        }
        Collections.sort(out, (x, y) -> Integer.compare(x.run, y.run));
        return out;
    }

    private static final class Existing {
        final int run;
        final File file;
        final long bytes;

        Existing(int run, File file, long bytes) {
            this.run = run;
            this.file = file;
            this.bytes = bytes;
        }
    }
}
