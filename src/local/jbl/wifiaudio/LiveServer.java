package local.jbl.wifiaudio;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

final class LiveServer implements Closeable {
    private final ServerSocket listener = new ServerSocket();
    private final InetAddress renderer;
    private final LiveAudio.Format format;
    private final LiveTiming timing;
    private final LiveProfile profile;
    private final String path;
    private volatile Client client;
    private volatile Socket handshake;
    volatile String event = "Waiting for renderer HTTP";
    volatile int gets;
    volatile long lastWriteMs = now();
    volatile long lastPayloadMs;
    volatile long lastQueueMs;
    volatile long worstQueueMs;
    volatile long worstPayloadMs;
    volatile int sendBufferBytes;
    final AtomicLong bytes = new AtomicLong();
    final AtomicLong drops = new AtomicLong();

    LiveServer(InetAddress local, InetAddress renderer, LiveAudio.Format format, LiveTiming timing,
            LiveProfile profile) throws IOException {
        this.renderer = renderer;
        this.format = format;
        this.timing = timing;
        this.profile = profile;
        path = "/" + UUID.randomUUID() + format.suffix;
        try {
            listener.bind(new InetSocketAddress(local, 0), 4);
        } catch (IOException error) {
            close();
            throw error;
        }
    }

    String url() {
        return "http://" + listener.getInetAddress().getHostAddress() + ":" + listener.getLocalPort() + path;
    }

    void start() {
        new Thread(this::accept, "live-http-listen").start();
    }

    void offer(byte[] audio) {
        Client current = client;
        if (current == null) return;
        if (current.queue.offer(new Payload(audio))) drops.incrementAndGet();
    }

    boolean idleFor(long timeoutMs) {
        return now() - lastWriteMs >= timeoutMs;
    }

    void expireStalledClient(long timeoutMs) {
        Client current = client;
        if (current != null && now() - current.lastProgress >= timeoutMs) {
            closeSocket(current.socket);
            event = "Renderer stopped reading live HTTP";
        }
    }

    private void accept() {
        while (!listener.isClosed()) {
            Socket socket = null;
            boolean ownedByWriter = false;
            try {
                socket = listener.accept();
                handshake = socket;
                if (listener.isClosed() || !renderer.equals(socket.getInetAddress())) continue;
                socket.setSoTimeout(2000);
                socket.setSendBufferSize(profile.sendBufferBytes);
                socket.setTcpNoDelay(true);
                BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
                String[] request = ClipServer.line(input).split(" ");
                if (request.length != 3 || !path.equals(request[1])) continue;
                boolean get = "GET".equals(request[0]);
                if (!get && !"HEAD".equals(request[0])) continue;
                String range = "";
                for (int i = 0; ; i++) {
                    String line = ClipServer.line(input);
                    if (line.isEmpty()) break;
                    if (i >= 31) throw new IOException("Too many request headers");
                    if (line.toLowerCase(Locale.ROOT).startsWith("range:")) range = line.substring(6).trim();
                }
                // A stream has no byte offsets. Ignore a start-of-stream probe and report diagnostics for seeking.
                if (!range.isEmpty() && !range.matches("(?i)bytes=0-([0-9]+)?")) {
                    event = "Renderer requested an unsupported live byte offset";
                    ClipServer.write(socket.getOutputStream(), "HTTP/1.1 416 Range Not Satisfiable\r\n"
                            + "Content-Length: 0\r\nConnection: close\r\n\r\n");
                    continue;
                }
                if (get) {
                    ownedByWriter = begin(socket);
                } else {
                    ClipServer.write(socket.getOutputStream(), headers());
                    event = "Renderer requested HEAD for " + format;
                }
            } catch (IOException error) {
                if (!listener.isClosed()) event = "Renderer HTTP request closed or invalid";
            } finally {
                if (!ownedByWriter) closeSocket(socket);
                handshake = null;
            }
        }
    }

    private synchronized boolean begin(Socket socket) {
        if (listener.isClosed()) return false;
        if (client != null) closeSocket(client.socket);
        Client next = new Client(socket, profile.queueCapacity(format));
        client = next;
        gets++;
        timing.mark(LiveTiming.Event.GET);
        event = "Renderer opened live " + format + " GET";
        new Thread(() -> write(next), "live-http-send").start();
        return true;
    }

    private String headers() {
        return "HTTP/1.1 200 OK\r\nContent-Type: " + format.mime
                + "\r\nAccept-Ranges: none\r\ntransferMode.dlna.org: Streaming\r\n"
                + "Cache-Control: no-store\r\nConnection: close\r\n\r\n";
    }

    private void write(Client current) {
        try (Socket socket = current.socket) {
            OutputStream out = socket.getOutputStream();
            sendBufferBytes = socket.getSendBufferSize();
            ClipServer.write(out, headers());
            out.write(format.preamble());
            while (!socket.isClosed() && !listener.isClosed()) {
                Payload block = current.queue.poll(250, TimeUnit.MILLISECONDS);
                if (block == null) continue;
                long queueMs = Math.max(0, now() - block.enqueuedMs);
                out.write(block.bytes);
                recordWrite(current, block, queueMs);
            }
        } catch (IOException ignored) {
            // A renderer can reopen the endpoint with a fresh GET.
        } catch (InterruptedException ignored) {
            Thread.currentThread().interrupt();
        } finally {
            synchronized (this) {
                if (client == current) {
                    client = null;
                    if (!listener.isClosed()) event = "Renderer closed live GET; waiting for reconnect";
                }
            }
        }
    }

    private synchronized void recordWrite(Client writer, Payload payload, long queueMs) {
        if (client != writer) return;
        timing.mark(LiveTiming.Event.WRITE);
        bytes.addAndGet(payload.bytes.length);
        writer.lastProgress = now();
        lastWriteMs = writer.lastProgress;
        long elapsed = Math.max(0, writer.lastProgress - payload.enqueuedMs);
        worstQueueMs = Math.max(worstQueueMs, queueMs);
        lastQueueMs = queueMs;
        worstPayloadMs = Math.max(worstPayloadMs, elapsed);
        lastPayloadMs = elapsed;
    }

    @Override public synchronized void close() {
        try {
            listener.close();
        } catch (IOException ignored) { }
        closeSocket(handshake);
        Client current = client;
        if (current != null) closeSocket(current.socket);
        client = null;
    }

    private static void closeSocket(Socket socket) {
        if (socket == null) return;
        try {
            socket.close();
        } catch (IOException ignored) { }
    }

    private static long now() {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime());
    }

    static final class Payload {
        final byte[] bytes;
        final long enqueuedMs = now();

        Payload(byte[] bytes) { this.bytes = bytes; }
    }

    static final class PendingAudio {
        private final ArrayBlockingQueue<Payload> blocks;

        PendingAudio(int capacity) { blocks = new ArrayBlockingQueue<>(capacity); }

        boolean offer(Payload payload) {
            if (blocks.offer(payload)) return false;
            boolean dropped = blocks.poll() != null;
            blocks.offer(payload);
            return dropped;
        }

        Payload poll(long timeout, TimeUnit unit) throws InterruptedException {
            return blocks.poll(timeout, unit);
        }
    }

    private static final class Client {
        final Socket socket;
        final PendingAudio queue;
        volatile long lastProgress = now();

        Client(Socket socket, int capacity) {
            this.socket = socket;
            this.queue = new PendingAudio(capacity);
        }
    }
}
