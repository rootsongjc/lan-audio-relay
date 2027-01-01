package local.jbl.wifiaudio;

import java.io.BufferedInputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

final class RenderingKeepAliveFixture {
    private static final String TYPE = Dlna.RENDERING + "1";
    private static final String GET = "GetVolume";
    private static final String SET = "SetVolume";

    public static void main(String[] args) throws Exception {
        check(0, false);
        check(1, false);
        check(2, false);
        check(0, true);
        System.out.println("RenderingControl keep-alive fixture passed fresh sockets, bounded read-only EOF recovery, "
                + "truncated-body handling and no SetVolume replay.");
    }

    private static void check(int brokenReads, boolean brokenSet) throws Exception {
        Inet4Address ip = (Inet4Address) InetAddress.getByName("127.0.0.1");
        try (ServerSocket listener = new ServerSocket()) {
            listener.bind(new InetSocketAddress(ip, 0));
            listener.setSoTimeout(3500);
            Dlna.Wifi wifi = new Dlna.Wifi(new android.net.Network(), ip, 8);
            URI endpoint = URI.create("http://127.0.0.1:" + listener.getLocalPort() + "/render?fixture=1");
            Dlna.Renderer renderer = new Dlna.Renderer(wifi, ip, endpoint, "Fixture", TYPE,
                    new RenderingVolume.Endpoint(TYPE, endpoint, endpoint), null);
            FutureTask<Void> fixture = new FutureTask<>(() -> {
                fixed(listener, GET, response(GET, "<CurrentVolume>27</CurrentVolume>"), false);
                fixed(listener, SET, response(SET, ""), brokenSet);
                if (!brokenSet) {
                    if (brokenReads >= 1) {
                        try (Socket socket = receive(listener, GET)) {
                            // Drop the first verification connection before writing any HTTP response.
                        }
                    }
                    if (brokenReads == 2) {
                        fixed(listener, GET, response(GET, "<CurrentVolume>28</CurrentVolume>"), true);
                    } else {
                        chunked(listener, GET, response(GET, "<CurrentVolume>28</CurrentVolume>"));
                    }
                }
                listener.setSoTimeout(250);
                try (Socket extra = listener.accept()) {
                    throw new AssertionError("Unexpected additional HTTP action");
                } catch (SocketTimeoutException expected) {
                    return null;
                }
            });
            Thread thread = new Thread(fixture, "rendering-keepalive-fixture");
            thread.setDaemon(true);
            thread.start();
            RenderingVolume.Capability capability = new RenderingVolume.Capability(true, true, true, 0, 100, 1);
            try {
                int volume = RenderingVolume.setTarget(renderer, capability, 27, 28);
                if (brokenSet || brokenReads > 1 || volume != 28) throw new AssertionError("Unexpected success");
            } catch (RenderingVolume.Failure error) {
                String expected = brokenSet ? "SetVolume 写入未确认"
                        : brokenReads == 2 ? "已重试一次只读回读" : null;
                if (expected == null || !error.getMessage().contains(expected)) throw error;
            }
            try {
                fixture.get(7, TimeUnit.SECONDS);
            } catch (ExecutionException error) {
                throw new AssertionError("Bad HTTP exchange", error.getCause());
            }
        }
    }

    private static Socket receive(ServerSocket listener, String expectedAction) throws Exception {
        Socket socket = listener.accept();
        try {
            socket.setSoTimeout(2000);
            InputStream in = new BufferedInputStream(socket.getInputStream());
            require("POST /render?fixture=1 HTTP/1.1".equals(ClipServer.line(in)), "Request target");
            int length = 0;
            String action = null;
            String connection = null;
            for (String line; !(line = ClipServer.line(in)).isEmpty();) {
                int colon = line.indexOf(':');
                String name = line.substring(0, colon).toLowerCase(Locale.ROOT);
                String value = line.substring(colon + 1).trim();
                if ("content-length".equals(name)) length = Integer.parseInt(value);
                if ("soapaction".equals(name)) action = value;
                if ("connection".equals(name)) connection = value;
            }
            require("close".equals(connection), "Each action requests connection close");
            require(("\"" + TYPE + "#" + expectedAction + "\"").equals(action), "SOAP action ordering");
            String body = new String(in.readNBytes(length), StandardCharsets.UTF_8);
            require(body.contains("<InstanceID>0</InstanceID><Channel>Master</Channel>"), "Instance and channel");
            if (SET.equals(expectedAction)) require(body.contains("<DesiredVolume>28</DesiredVolume>"), "Write value");
            return socket;
        } catch (Exception | AssertionError error) {
            socket.close();
            throw error;
        }
    }

    private static void fixed(ServerSocket listener, String action, String body, boolean truncate) throws Exception {
        try (Socket socket = receive(listener, action)) {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            OutputStream out = socket.getOutputStream();
            // Advertise keep-alive, then close anyway, like firmware that makes pooled sockets stale.
            ClipServer.write(out, "HTTP/1.1 200 OK\r\nConnection: keep-alive\r\nContent-Length: "
                    + bytes.length + "\r\n\r\n");
            out.write(bytes, 0, truncate ? bytes.length / 2 : bytes.length);
        }
    }

    private static void chunked(ServerSocket listener, String action, String body) throws Exception {
        try (Socket socket = receive(listener, action)) {
            OutputStream out = socket.getOutputStream();
            ClipServer.write(out, "HTTP/1.1 100 Continue\r\n\r\nHTTP/1.1 200 OK\r\n"
                    + "Transfer-Encoding: chunked\r\nConnection: close\r\n\r\n"
                    + Integer.toHexString(body.length()) + "\r\n" + body + "\r\n0\r\n\r\n");
        }
    }

    private static String response(String action, String fields) {
        return "<s:Envelope xmlns:s=\"http://schemas.xmlsoap.org/soap/envelope/\"><s:Body>"
                + "<u:" + action + "Response xmlns:u=\"" + TYPE + "\">" + fields + "</u:" + action
                + "Response></s:Body></s:Envelope>";
    }

    private static void require(boolean condition, String diagnostic) {
        if (!condition) throw new AssertionError(diagnostic);
    }
}
