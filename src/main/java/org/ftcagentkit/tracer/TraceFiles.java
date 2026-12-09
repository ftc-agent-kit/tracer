package org.ftcagentkit.tracer;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The on-hub folder of Trace files: claims the next run number, creates its file and deletes the
 * oldest Traces so a new run always has room under the total limit.
 */
final class TraceFiles {
    static final long DEFAULT_RUN_LIMIT = 64L << 20;
    static final long DEFAULT_TOTAL_LIMIT = 512L << 20;

    static final Pattern TRACE_NAME = Pattern.compile("(\\d{5,})-.*\\.txt");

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

    /**
     * Guards the claims below. Static, because the writer of a run from before Restart Robot can
     * still be claiming through the TraceFiles of the old Session. Only writer threads take it.
     */
    private static final Object CLAIMS = new Object();
    /** The highest run number claimed in each folder by this app process, so no number comes back. */
    private static final Map<String, Integer> HIGHEST_CLAIMED = new HashMap<>();
    /** Trace files whose writer has not finished. Deleting old Traces skips them. */
    private static final Set<File> LIVE = new HashSet<>();

    /**
     * Deletes old Traces, then claims the next run number and creates its empty file, as one step
     * for every writer in the app. Call {@link #release} when the writer is done with the file.
     */
    Opened next(String opModeName, long wallMillis) throws IOException {
        synchronized (CLAIMS) {
            if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
                throw new IllegalStateException("cannot create " + dir);
            }
            List<Existing> traces = existing(dir);
            int newestOnDisk = traces.isEmpty() ? 0 : traces.get(traces.size() - 1).run;
            Integer claimed = HIGHEST_CLAIMED.get(dir.getAbsolutePath());
            int run = Math.max(newestOnDisk, claimed == null ? 0 : claimed) + 1;
            long total = 0;
            for (Existing t : traces) total += t.bytes;
            for (Existing t : traces) {
                if (total <= totalLimit - runLimit) break;
                if (!LIVE.contains(t.file) && t.file.delete()) total -= t.bytes;
            }
            String stamp = new SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(new Date(wallMillis));
            File file;
            while (!(file = new File(dir, String.format(Locale.US, "%05d-%s-%s.txt", run, safeName(opModeName), stamp))).createNewFile()) {
                run++;
            }
            HIGHEST_CLAIMED.put(dir.getAbsolutePath(), run);
            LIVE.add(file);
            return new Opened(run, file);
        }
    }

    static void release(Opened o) {
        synchronized (CLAIMS) {
            LIVE.remove(o.file);
        }
    }

    static String safeName(String opModeName) {
        String s = opModeName == null ? "" : opModeName.replaceAll("[^A-Za-z0-9_]", "_");
        if (s.length() > 40) s = s.substring(0, 40);
        return s.isEmpty() ? "_" : s;
    }

    /** The Trace files in {@code dir}, the oldest run first. */
    static List<Existing> existing(File dir) {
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

    /** True when the file's last line is its {@code #end} line, so its run finished writing it. */
    static boolean complete(File f) {
        try (RandomAccessFile in = new RandomAccessFile(f, "r")) {
            long length = in.length();
            int n = (int) Math.min(length, 256);
            byte[] tail = new byte[n];
            in.seek(length - n);
            in.readFully(tail);
            String text = new String(tail, StandardCharsets.UTF_8);
            int lastLine = text.lastIndexOf('\n', text.length() - 2);
            return text.endsWith("\n") && text.startsWith("#end\t", lastLine + 1);
        } catch (IOException e) {
            return false;
        }
    }

    static final class Existing {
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
