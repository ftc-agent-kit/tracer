package org.ftcagentkit.tracer;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * How much of a run the Tracer records, read from the file {@code mode} in the Trace folder at
 * each init. A team changes it from the Driver Station with {@link TracerSettings}, or over adb.
 */
enum TracerMode {
    /** Records nothing and writes no Trace. The OpMode gets the SDK's own hardware map and telemetry. */
    OFF,
    /**
     * Records lifecycle, gamepads, {@link Tracer#log} and {@link Tracer#loopStart}, but leaves the
     * OpMode's hardware map and telemetry as the SDK made them.
     */
    LOG_ONLY,
    /** Also replaces the hardware map and telemetry, to record device commands, reads and telemetry. */
    FULL;

    static final String FILE_NAME = "mode";
    static final TracerMode DEFAULT = FULL;
    private static final int MAX_FILE_BYTES = 64;

    boolean wrapsOpMode() {
        return this == FULL;
    }

    /** The mode that records one step more, or this one if it is {@link #FULL}. */
    TracerMode more() {
        TracerMode[] all = values();
        return all[Math.min(ordinal() + 1, all.length - 1)];
    }

    /** The mode that records one step less, or this one if it is {@link #OFF}. */
    TracerMode less() {
        return values()[Math.max(ordinal() - 1, 0)];
    }

    static File file(File dir) {
        return new File(dir, FILE_NAME);
    }

    /**
     * The saved mode. A missing file means {@link #DEFAULT}. A file that cannot be read or does
     * not name a mode also means {@link #DEFAULT}, and is reported to {@code log}.
     */
    static TracerMode read(File dir, LogSink log) {
        File f = file(dir);
        if (!f.exists()) return DEFAULT;
        String text;
        try {
            text = readSmall(f);
        } catch (IOException e) {
            log.warn("cannot read " + f.getPath() + "; using mode " + DEFAULT, e);
            return DEFAULT;
        }
        TracerMode parsed = parse(text);
        if (parsed == null) {
            log.warn("mode file " + f.getPath() + " says \"" + text.trim() + "\"; using mode " + DEFAULT, null);
            return DEFAULT;
        }
        return parsed;
    }

    /** {@code OFF}, {@code LOG_ONLY} or {@code FULL}, in any case, with surrounding space; else null. */
    static TracerMode parse(String text) {
        String s = text.trim().toUpperCase(Locale.US);
        for (TracerMode m : values()) {
            if (m.name().equals(s)) return m;
        }
        return null;
    }

    /** Saves the mode for every later init, until the file is changed or deleted. */
    void save(File dir) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs() && !dir.isDirectory()) {
            throw new IOException("cannot create " + dir);
        }
        try (FileOutputStream out = new FileOutputStream(file(dir))) {
            out.write((name() + "\n").getBytes(StandardCharsets.UTF_8));
            out.getFD().sync();
        }
    }

    private static String readSmall(File f) throws IOException {
        try (InputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream buf = new ByteArrayOutputStream();
            byte[] chunk = new byte[MAX_FILE_BYTES];
            int n;
            while ((n = in.read(chunk)) > 0 && buf.size() <= MAX_FILE_BYTES) buf.write(chunk, 0, n);
            return new String(buf.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
