package local.jbl.wifiaudio;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Consumer;

final class ClipServer implements Closeable {
    private final ServerSocket server = new ServerSocket();
    private final InetAddress renderer;
    private final byte[] media;
    private final String mime;
    private final String path;
    private final Consumer<String> event;
    private volatile Socket active;

    ClipServer(InetAddress wifi, InetAddress renderer, byte[] media, String mime, String suffix,
            Consumer<String> event) throws IOException {
        this.renderer = renderer;
        this.media = media;
        this.mime = mime;
        this.path = "/" + UUID.randomUUID() + suffix;
        this.event = event;
        try {
            server.bind(new InetSocketAddress(wifi, 0), 4);
        } catch (IOException error) {
            close();
            throw error;
        }
    }

    String url() {
        return "http://" + server.getInetAddress().getHostAddress() + ":" + server.getLocalPort() + path;
    }

    void start() {
        Thread listener = new Thread(() -> {
            while (!server.isClosed()) {
                try (Socket socket = server.accept()) {
                    active = socket;
                    if (server.isClosed()) return;
                    if (!renderer.equals(socket.getInetAddress())) continue;
                    socket.setSoTimeout(3000);
                    handle(socket);
                } catch (IOException ignore) {
                    // A disconnected renderer may retry until the serving window closes.
                } finally {
                    active = null;
                }
            }
        }, "test-clip-http");
        listener.start();
    }

    private void handle(Socket socket) throws IOException {
        InputStream in = new BufferedInputStream(socket.getInputStream());
        String[] first = line(in).split(" ");
        if (first.length != 3 || !path.equals(first[1])
                || (!"GET".equals(first[0]) && !"HEAD".equals(first[0]))) return;
        String range = null;
        for (int i = 0; i < 32; i++) {
            String header = line(in);
            if (header.isEmpty()) break;
            if (i == 31) throw new IOException("Too many headers");
            if (header.toLowerCase(Locale.ROOT).startsWith("range:")) range = header.substring(6).trim();
        }

        OutputStream out = socket.getOutputStream();
        int start = 0;
        int end = media.length - 1;
        if (range != null) {
            try {
                if (!range.matches("bytes=[0-9]*-[0-9]*")) throw new NumberFormatException();
                int dash = range.indexOf('-');
                if (dash == 6) {
                    int suffix = Integer.parseInt(range.substring(dash + 1));
                    start = Math.max(0, media.length - suffix);
                } else {
                    start = Integer.parseInt(range.substring(6, dash));
                    if (dash + 1 < range.length()) end = Math.min(end, Integer.parseInt(range.substring(dash + 1)));
                }
                if (start > end) throw new NumberFormatException();
            } catch (NumberFormatException invalid) {
                write(out, "HTTP/1.1 416 Range Not Satisfiable\r\nContent-Range: bytes */" + media.length
                        + "\r\nContent-Length: 0\r\nConnection: close\r\n\r\n");
                return;
            }
        }

        int length = end - start + 1;
        String headers = range == null ? "HTTP/1.1 200 OK\r\n" : "HTTP/1.1 206 Partial Content\r\n"
                + "Content-Range: bytes " + start + "-" + end + "/" + media.length + "\r\n";
        write(out, headers + "Content-Type: " + mime + "\r\nContent-Length: " + length
                + "\r\nAccept-Ranges: bytes\r\ntransferMode.dlna.org: Streaming\r\n"
                + "Cache-Control: no-store\r\nConnection: close\r\n\r\n");
        if ("GET".equals(first[0])) {
            out.write(media, start, length);
            out.flush();
            event.accept("JBL test HTTP: sent " + length + " of " + media.length + " bytes in one request.");
        } else {
            event.accept("JBL test HTTP: renderer requested headers.");
        }
    }

    static String line(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        for (int i = 0; i < 2048; i++) {
            int value = in.read();
            if (value == -1) throw new EOFException();
            if (value == '\n') return new String(bytes.toByteArray(), StandardCharsets.US_ASCII);
            if (value != '\r') bytes.write(value);
        }
        throw new IOException("Request line too long");
    }

    static void write(OutputStream out, String value) throws IOException {
        out.write(value.getBytes(StandardCharsets.US_ASCII));
    }

    @Override public void close() {
        try {
            server.close();
        } catch (IOException ignored) { }
        Socket current = active;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) { }
        }
    }
}
