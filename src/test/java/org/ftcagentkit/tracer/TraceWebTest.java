package org.ftcagentkit.tracer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.qualcomm.robotcore.util.WebHandlerManager;

import org.firstinspires.ftc.ftccommon.external.WebHandlerRegistrar;
import org.firstinspires.ftc.robotcore.internal.webserver.WebHandler;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import fi.iki.elonen.NanoHTTPD;
import fi.iki.elonen.NanoHTTPD.Response;

public class TraceWebTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    private static String body(Response r) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (InputStream in = r.getData()) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void write(File f, String text) throws Exception {
        Files.write(f.toPath(), text.getBytes(StandardCharsets.UTF_8));
    }

    /** The handlers the SDK's web server would hold after the registrar ran. */
    private static Map<String, WebHandler> registered(File dir) {
        Map<String, WebHandler> handlers = new HashMap<>();
        WebHandlerManager manager = (WebHandlerManager) Proxy.newProxyInstance(TraceWebTest.class.getClassLoader(),
                new Class<?>[] {WebHandlerManager.class}, (proxy, method, args) -> {
                    if (method.getName().equals("register")) handlers.put((String) args[0], (WebHandler) args[1]);
                    return null;
                });
        TraceWeb.register(manager, dir);
        return handlers;
    }

    private static NanoHTTPD.IHTTPSession request(String name) {
        Map<String, List<String>> params = name == null ? Collections.emptyMap()
                : Collections.singletonMap("name", Collections.singletonList(name));
        return (NanoHTTPD.IHTTPSession) Proxy.newProxyInstance(TraceWebTest.class.getClassLoader(),
                new Class<?>[] {NanoHTTPD.IHTTPSession.class}, (proxy, method, args) -> {
                    if (method.getName().equals("getParameters")) return params;
                    throw new UnsupportedOperationException(method.getName());
                });
    }

    @Test public void theRegistrarHasTheShapeTheSdkCalls() throws Exception {
        // AnnotatedHooksClassFilter takes a public static @WebHandlerRegistrar method of two parameters.
        Method m = TraceWeb.class.getMethod("register", android.content.Context.class, WebHandlerManager.class);
        assertTrue(m.isAnnotationPresent(WebHandlerRegistrar.class));
        assertTrue(Modifier.isStatic(m.getModifiers()) && Modifier.isPublic(m.getModifiers()));
        assertTrue(Modifier.isPublic(TraceWeb.class.getModifiers()));
    }

    @Test public void listsTracesNewestFirst() throws Exception {
        File dir = tmp.getRoot();
        write(new File(dir, "00001-Auto-20261209-100000.txt"), "#tracer\t2\n#run\t1\n#opmode\t<Auto> & \"Red\"\n#end\t1.000\t0\t40\n");
        write(new File(dir, "00002-TeleOp-20261209-100100.txt"), "#tracer\t2\n#run\t2\n#opmode\tTeleOp\n");
        write(new File(dir, TracerMode.FILE_NAME), "FULL\n");

        Response r = registered(dir).get(TraceWeb.LIST).getResponse(request(null));
        String html = body(r);
        assertEquals(Response.Status.OK, r.getStatus());
        assertEquals("no-store", r.getHeader("cache-control"));
        int second = html.indexOf("?name=00002-TeleOp-20261209-100100.txt\">2</a>");
        int first = html.indexOf("?name=00001-Auto-20261209-100000.txt\">1</a>");
        assertTrue(html, second > 0 && first > second);
        assertTrue(html, html.contains("<td>&lt;Auto&gt; &amp; &quot;Red&quot;</td>"));
        assertTrue(html, html.contains("<td>TeleOp</td><td>" + new File(dir, "00002-TeleOp-20261209-100100.txt").length() + "</td><td>no</td>"));
        assertTrue(html, html.matches("(?s).*<td>\\d+</td><td>yes</td>.*"));
        assertFalse(html, html.contains("mode"));
    }

    @Test public void servesATraceAsText() throws Exception {
        File dir = tmp.getRoot();
        String text = "#tracer\t2\n#opmode\tTeleOp\n12.000\tdev:shooter.setPower\t0.5\n";
        write(new File(dir, "00007-TeleOp-20261209-100100.txt"), text);

        Response r = registered(dir).get(TraceWeb.FILE).getResponse(request("00007-TeleOp-20261209-100100.txt"));
        assertEquals(Response.Status.OK, r.getStatus());
        assertEquals("text/plain; charset=utf-8", r.getMimeType());
        assertEquals("no-store", r.getHeader("cache-control"));
        assertEquals(text, body(r));
    }

    @Test public void servesNothingButTraceFilesInTheFolder() throws Exception {
        File root = tmp.getRoot();
        File dir = new File(root, "tracer");
        assertTrue(dir.mkdir());
        write(new File(root, "00001-Secret-20261209-100000.txt"), "outside the folder\n");
        write(new File(dir, TracerMode.FILE_NAME), "FULL\n");
        write(new File(dir, "00002-x.txt.bak"), "not a Trace\n");
        // A folder named like a Trace, so a name through it reaches a real file outside.
        assertTrue(new File(dir, "00009-d").mkdir());
        assertTrue(new File(dir, "00009-d/../../00001-Secret-20261209-100000.txt").isFile());
        WebHandler file = registered(dir).get(TraceWeb.FILE);

        for (String name : new String[] {null, "", "mode", "../00001-Secret-20261209-100000.txt",
                "..\\00001-Secret-20261209-100000.txt", "00001-../../00001-Secret-20261209-100000.txt",
                "/00001-Secret-20261209-100000.txt", "00009-d/../../00001-Secret-20261209-100000.txt", "00002-x.txt.bak", "00003-Missing-20261209-100000.txt"}) {
            Response r = file.getResponse(request(name));
            assertEquals(String.valueOf(name), Response.Status.NOT_FOUND, r.getStatus());
            assertEquals("No such Trace.\n", body(r));
        }
    }
}
