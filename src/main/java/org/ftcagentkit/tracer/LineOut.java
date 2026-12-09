package org.ftcagentkit.tracer;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;

/**
 * Builds one Trace line at a time as UTF-8 bytes in a reused buffer, so the writer can check the
 * per-run size limit before the line reaches the file. Tabs and line breaks inside a field become
 * spaces, which keeps one entry per line and three fields per entry.
 */
final class LineOut {
    private final OutputStream out;
    private byte[] line = new byte[512];
    private int length;
    private final byte[] pending = new byte[1 << 16];
    private int pendingLength;
    private long written;

    LineOut(OutputStream out) {
        this.out = out;
    }

    LineOut text(CharSequence s) {
        for (int i = 0, n = s.length(); i < n; i++) {
            char c = s.charAt(i);
            if (c < 0x80) {
                byteOut(c == '\t' || c == '\n' || c == '\r' ? ' ' : c);
            } else if (c < 0x800) {
                byteOut(0xC0 | (c >> 6));
                byteOut(0x80 | (c & 0x3F));
            } else if (Character.isHighSurrogate(c) && i + 1 < n && Character.isLowSurrogate(s.charAt(i + 1))) {
                int cp = Character.toCodePoint(c, s.charAt(++i));
                byteOut(0xF0 | (cp >> 18));
                byteOut(0x80 | ((cp >> 12) & 0x3F));
                byteOut(0x80 | ((cp >> 6) & 0x3F));
                byteOut(0x80 | (cp & 0x3F));
            } else if (Character.isSurrogate(c)) {
                byteOut('?');
            } else {
                byteOut(0xE0 | (c >> 12));
                byteOut(0x80 | ((c >> 6) & 0x3F));
                byteOut(0x80 | (c & 0x3F));
            }
        }
        return this;
    }

    LineOut tab() {
        byteOut('\t');
        return this;
    }

    LineOut integer(long v) {
        if (v == Long.MIN_VALUE) return text(Long.toString(v));
        if (v < 0) {
            byteOut('-');
            v = -v;
        }
        int start = length;
        do {
            byteOut((int) ('0' + v % 10));
            v /= 10;
        } while (v != 0);
        for (int i = start, j = length - 1; i < j; i++, j--) {
            byte t = line[i];
            line[i] = line[j];
            line[j] = t;
        }
        return this;
    }

    /** Whole numbers print without a decimal point; everything else as {@link Double#toString}. */
    LineOut number(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) {
            if (v == 0 && 1 / v < 0) return text("-0");
            return integer((long) v);
        }
        return text(Double.toString(v));
    }

    /** Microseconds as milliseconds with exactly three decimals. */
    LineOut millis(long micros) {
        if (micros < 0) {
            byteOut('-');
            micros = -micros;
        }
        integer(micros / 1000);
        byteOut('.');
        long frac = micros % 1000;
        byteOut((int) ('0' + frac / 100));
        byteOut((int) ('0' + frac / 10 % 10));
        byteOut((int) ('0' + frac % 10));
        return this;
    }

    /** Bytes in the line being built, newline included. */
    int pendingLineBytes() {
        return length + 1;
    }

    void endLine() throws IOException {
        byteOut('\n');
        if (pendingLength + length > pending.length) flushPending();
        if (length > pending.length) {
            out.write(line, 0, length);
        } else {
            System.arraycopy(line, 0, pending, pendingLength, length);
            pendingLength += length;
        }
        written += length;
        length = 0;
    }

    void discardLine() {
        length = 0;
    }

    long written() {
        return written;
    }

    void flush() throws IOException {
        flushPending();
        out.flush();
    }

    /**
     * Flushes, then has the OS put the file on storage. A flush alone leaves the bytes in memory,
     * where a brownout or a pulled battery loses them.
     */
    void sync() throws IOException {
        flush();
        if (out instanceof FileOutputStream) ((FileOutputStream) out).getFD().sync();
    }

    void close() throws IOException {
        try {
            flush();
        } finally {
            out.close();
        }
    }

    private void flushPending() throws IOException {
        if (pendingLength > 0) {
            out.write(pending, 0, pendingLength);
            pendingLength = 0;
        }
    }

    private void byteOut(int b) {
        if (length == line.length) {
            byte[] grown = new byte[line.length * 2];
            System.arraycopy(line, 0, grown, 0, length);
            line = grown;
        }
        line[length++] = (byte) b;
    }
}
