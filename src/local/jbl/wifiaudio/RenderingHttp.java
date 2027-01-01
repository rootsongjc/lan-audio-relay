package local.jbl.wifiaudio;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

final class RenderingHttp {
    private static final int MAX_BODY = 128 * 1024;

    // Use one network-bound socket per action so a POST never inherits a stale pool connection or replays.
    static byte[] post(Dlna.Wifi wifi, URI endpoint, String action, String body) throws IOException {
        endpoint = URI.create(endpoint.toASCIIString());
        int port = endpoint.getPort() == -1 ? 80 : endpoint.getPort();
        String target = endpoint.getRawPath();
        if (target == null || target.isEmpty()) target = "/";
        if (endpoint.getRawQuery() != null) target += "?" + endpoint.getRawQuery();
        String host = endpoint.getHost() + (port == 80 ? "" : ":" + port);
        byte[] payload = body.getBytes(StandardCharsets.UTF_8);
        try (Socket socket = wifi.network.getSocketFactory().createSocket()) {
            socket.connect(new InetSocketAddress(endpoint.getHost(), port), 1600);
            OutputStream out = socket.getOutputStream();
            ClipServer.write(out, "POST " + target + " HTTP/1.1\r\nHost: " + host + "\r\n"
                    + "SOAPACTION: " + action + "\r\nContent-Type: text/xml; charset=\"utf-8\"\r\n"
                    + "Accept-Encoding: identity\r\nContent-Length: " + payload.length + "\r\nConnection: close\r\n\r\n");
            out.write(payload);
            out.flush();
            try {
                return response(new BufferedInputStream(new ResponseInput(socket)));
            } catch (EOFException cause) {
                EOFException error = new EOFException(cause.getMessage() == null
                        ? "HTTP 响应提前结束" : cause.getMessage());
                error.initCause(cause);
                throw error;
            }
        }
    }

    private static byte[] response(InputStream in) throws IOException {
        for (int interim = 0; interim < 5; interim++) {
            String status = ClipServer.line(in);
            if (!status.matches("HTTP/1\\.[01] [1-5][0-9]{2}( .*)?")) throw new IOException("Invalid HTTP status line");
            int code = Integer.parseInt(status.substring(9, 12));
            Headers headers = readHeaders(in);
            if (code == 101) throw new IOException("Unexpected HTTP protocol switch");
            if (code < 200) continue;
            if (code >= 300) {
                byte[] fault = new byte[0];
                try {
                    if (code != 304) fault = readBody(in, headers);
                } catch (IOException ignored) {
                    // Keep the known HTTP error even when the renderer truncates its fault body.
                }
                throw Dlna.httpFailure(code, fault);
            }
            return code == 204 ? new byte[0] : readBody(in, headers);
        }
        throw new IOException("Too many HTTP interim responses");
    }

    private static Headers readHeaders(InputStream in) throws IOException {
        Headers headers = new Headers();
        for (int i = 0; i < 64; i++) {
            String line = ClipServer.line(in);
            if (line.isEmpty()) return headers;
            int colon = line.indexOf(':');
            if (colon < 1) throw new IOException("Invalid HTTP response header");
            String name = line.substring(0, colon).toLowerCase(Locale.ROOT);
            String value = line.substring(colon + 1).trim();
            if ("content-length".equals(name)) {
                int length = number(value, 10);
                if (headers.length != -1 && length != headers.length) {
                    throw new IOException("Conflicting Content-Length");
                }
                headers.length = length;
            } else if ("transfer-encoding".equals(name)) {
                if (headers.chunked || !"chunked".equalsIgnoreCase(value)) {
                    throw new IOException("Unsupported Transfer-Encoding");
                }
                headers.chunked = true;
            }
        }
        throw new IOException("Too many HTTP response headers");
    }

    private static byte[] readBody(InputStream in, Headers headers) throws IOException {
        if (headers.chunked && headers.length != -1) throw new IOException("Ambiguous HTTP body framing");
        if (!headers.chunked && headers.length == -1) return Dlna.readBounded(in, MAX_BODY);
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        if (headers.chunked) {
            while (true) {
                String line = ClipServer.line(in);
                int separator = line.indexOf(';');
                int length = number((separator < 0 ? line : line.substring(0, separator)).trim(), 16);
                if (length == 0) break;
                copy(in, body, length);
                int cr = in.read();
                int lf = in.read();
                if (cr == -1 || lf == -1) throw new EOFException("Truncated HTTP chunk");
                if (cr != '\r' || lf != '\n') throw new IOException("Invalid HTTP chunk delimiter");
            }
            readHeaders(in);
        } else {
            copy(in, body, headers.length);
        }
        return body.toByteArray();
    }

    private static void copy(InputStream in, ByteArrayOutputStream out, int size) throws IOException {
        if (size > MAX_BODY - out.size()) throw new IOException("Response too large");
        byte[] buffer = new byte[Math.min(size, 4096)];
        for (int remaining = size; remaining > 0;) {
            int count = in.read(buffer, 0, Math.min(remaining, buffer.length));
            if (count < 0) throw new EOFException("Truncated HTTP response body");
            out.write(buffer, 0, count);
            remaining -= count;
        }
    }

    private static int number(String text, int radix) throws IOException {
        if (!text.matches(radix == 10 ? "[0-9]+" : "[0-9a-fA-F]+")) {
            throw new IOException("Invalid HTTP length");
        }
        try {
            return Integer.parseInt(text, radix);
        } catch (NumberFormatException error) {
            throw new IOException("HTTP length out of range", error);
        }
    }

    private static final class Headers {
        int length = -1;
        boolean chunked;
    }

    private static final class ResponseInput extends FilterInputStream {
        private final Socket socket;
        private final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3);

        ResponseInput(Socket socket) throws IOException {
            super(socket.getInputStream());
            this.socket = socket;
        }

        @Override public int read(byte[] bytes, int offset, int length) throws IOException {
            long remaining = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime());
            if (remaining <= 0) throw new SocketTimeoutException("HTTP response deadline exceeded");
            socket.setSoTimeout((int) Math.min(2000, remaining));
            return super.read(bytes, offset, length);
        }
    }
}
