package org.ftcagentkit.tracer;

import android.content.Context;

import com.qualcomm.robotcore.util.WebHandlerManager;

import org.firstinspires.ftc.ftccommon.external.WebHandlerRegistrar;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Pattern;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response;

/**
 * A read-only page on the Robot Controller's web server, {@code http://192.168.43.1:8080/tracer},
 * that lists the Traces and serves each one as text. It sends a file only when a browser asks for
 * it; it never streams a run.
 */
public final class TraceWeb {
    static final String LIST = "/tracer";
    static final String FILE = "/tracer/file";
    /** Only names the Tracer itself writes: no path separator and no dot before {@code .txt}. */
    static final Pattern SERVED_NAME = Pattern.compile("\\d{5,}-[A-Za-z0-9_-]*\\.txt");

    private TraceWeb() {
    }

    @WebHandlerRegistrar
    public static void register(Context context, WebHandlerManager manager) {
        register(manager, TracerHook.folder());
    }

    static void register(WebHandlerManager manager, File dir) {
        manager.register(LIST, session -> list(dir));
        manager.register(FILE, session -> {
            List<String> names = session.getParameters().get("name");
            return file(dir, names == null || names.isEmpty() ? null : names.get(0));
        });
    }

    static Response list(File dir) {
        StringBuilder html = new StringBuilder();
        html.append("<!DOCTYPE html><html><head><meta charset=\"utf-8\"><title>Tracer</title></head><body>\n")
                .append("<h1>Traces</h1>\n<p>").append(escape(dir.getPath()))
                .append(", newest first. A Trace without <code>#end</code> is still being written, or its run was cut off.</p>\n")
                .append("<table>\n<tr><th>Run</th><th>OpMode</th><th>Bytes</th><th>#end</th></tr>\n");
        List<TraceFiles.Existing> stored = TraceFiles.existing(dir);
        for (int i = stored.size() - 1; i >= 0; i--) {
            TraceFiles.Existing t = stored.get(i);
            String name = t.file.getName();
            if (!SERVED_NAME.matcher(name).matches()) continue;
            html.append("<tr><td><a href=\"").append(FILE).append("?name=").append(urlEncode(name)).append("\">")
                    .append(t.run).append("</a></td><td>").append(escape(opModeOf(t.file)))
                    .append("</td><td>").append(t.bytes)
                    .append("</td><td>").append(TraceFiles.complete(t.file) ? "yes" : "no").append("</td></tr>\n");
        }
        html.append("</table>\n</body></html>\n");
        return noStore(NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", html.toString()));
    }

    static Response file(File dir, String name) {
        if (name == null || !SERVED_NAME.matcher(name).matches()) return notFound();
        File f = new File(dir, name);
        if (!f.isFile()) return notFound();
        try {
            // The length now: a Trace still being written is served up to here.
            long length = f.length();
            Response r = NanoHTTPD.newFixedLengthResponse(Response.Status.OK, "text/plain; charset=utf-8",
                    new FileInputStream(f), length);
            r.addHeader("Content-Disposition", "inline; filename=\"" + name + "\"");
            return noStore(r);
        } catch (IOException e) {
            return notFound();
        }
    }

    /** The {@code #opmode} header line's value, or "?" before the header is written. */
    private static String opModeOf(File f) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            for (int i = 0; i < 8; i++) {
                String line = in.readLine();
                if (line == null) break;
                if (line.startsWith("#opmode\t")) return line.substring("#opmode\t".length());
            }
        } catch (IOException ignored) {
            // Deleted or unreadable since the listing; the row still shows.
        }
        return "?";
    }

    private static Response notFound() {
        return noStore(NanoHTTPD.newFixedLengthResponse(Response.Status.NOT_FOUND, "text/plain; charset=utf-8", "No such Trace.\n"));
    }

    private static Response noStore(Response r) {
        r.addHeader("Cache-Control", "no-store");
        return r;
    }

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (UnsupportedEncodingException e) {
            throw new AssertionError(e);
        }
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '<': out.append("&lt;"); break;
                case '>': out.append("&gt;"); break;
                case '&': out.append("&amp;"); break;
                case '"': out.append("&quot;"); break;
                case '\'': out.append("&#39;"); break;
                default: out.append(c);
            }
        }
        return out.toString();
    }
}
