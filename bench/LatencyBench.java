package local.jbl.wifiaudio;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

final class LatencyBench {
    private static final int TRIALS = 3;
    private static final int STALL_MS = 900;
    private static final int FRESH_MS = 60;

    public static void main(String[] args) throws Exception {
        compareQueues();
        System.out.println("WAV 44.1 kHz stereo, loopback, 4 KiB requested RX, " + STALL_MS + " ms paused reader");
        System.out.println("profile trial batch_ms queue_cap_ms tx_bytes steady_p95_ms queue_max_ms"
                + " enqueue_return_max_ms first_after_pause_age_ms recovery_ms drops");
        for (int i = 1; i <= TRIALS; i++) {
            for (LiveProfile profile : LiveProfile.values()) compare(profile, i);
        }
    }

    private static void compareQueues() throws InterruptedException {
        System.out.println("Controlled " + STALL_MS + " ms writer stall, application queue only");
        System.out.println("format profile queued_blocks queued_audio_ms oldest_block_age_ms dropped_blocks");
        for (LiveAudio.Format format : LiveAudio.Format.values()) {
            for (LiveProfile profile : LiveProfile.values()) {
                int capacity = profile.queueCapacity(format);
                LiveServer.PendingAudio queue = new LiveServer.PendingAudio(capacity);
                double periodMs = 1000.0 * profile.framesPerBlock(format) / LiveAudio.RATE;
                int produced = (int) Math.ceil(STALL_MS / periodMs);
                int drops = 0;
                for (int i = 0; i < produced; i++) {
                    if (queue.offer(new LiveServer.Payload(new byte[] {(byte) i}))) drops++;
                }
                int read = 0;
                for (LiveServer.Payload payload; (payload = queue.poll(0, TimeUnit.MILLISECONDS)) != null;) {
                    if ((payload.bytes[0] & 255) != (produced - capacity + read)) {
                        throw new AssertionError("Queue did not retain the freshest blocks");
                    }
                    read++;
                }
                if (read != capacity || drops != produced - capacity) throw new AssertionError("Invalid queue limit");
                System.out.printf(Locale.ROOT, "%s %s %d %.1f %.1f %d%n",
                        format, profile, read, read * periodMs, STALL_MS - (produced - read) * periodMs, drops);
            }
        }
    }

    private static void compare(LiveProfile profile, int trial) throws Exception {
        InetAddress local = InetAddress.getByName("127.0.0.1");
        LiveAudio.Format format = LiveAudio.Format.WAV;
        int frames = profile.framesPerBlock(format);
        long period = TimeUnit.SECONDS.toNanos(frames) / LiveAudio.RATE;
        long started = System.nanoTime();
        try (LiveServer server = new LiveServer(local, local, format, new LiveTiming(), profile);
                Socket client = new Socket()) {
            server.start();
            URI url = URI.create(server.url());
            client.setReceiveBufferSize(4096);
            client.setSoTimeout(3000);
            client.connect(new InetSocketAddress(local, url.getPort()));
            ClipServer.write(client.getOutputStream(), "GET " + url.getPath() + " HTTP/1.1\r\n"
                    + "Host: localhost\r\nConnection: close\r\n\r\n");
            BufferedInputStream in = new BufferedInputStream(client.getInputStream());
            if (!ClipServer.line(in).startsWith("HTTP/1.1 200")) throw new AssertionError("GET failed");
            while (!ClipServer.line(in).isEmpty()) { }
            if (in.readNBytes(44).length != 44) throw new AssertionError("Missing WAV header");

            Thread producer = new Thread(() -> produce(server, frames, period, started), "bench-wave-clock");
            producer.start();
            try {
                List<Long> ages = new ArrayList<>();
                byte[] block = new byte[frames * LiveAudio.CHANNELS * 2];
                long steadyEnd = elapsed(started) + 500;
                while (elapsed(started) < steadyEnd) ages.add(age(in, block, started));
                Collections.sort(ages);
                long steadyP95 = ages.get((int) Math.ceil(ages.size() * 0.95) - 1);

                Thread.sleep(STALL_MS);
                long resumed = elapsed(started);
                long firstAge = age(in, block, started);
                long currentAge = firstAge;
                while (currentAge > FRESH_MS && elapsed(started) - resumed < 2500) {
                    currentAge = age(in, block, started);
                }
                long recovery = currentAge <= FRESH_MS ? elapsed(started) - resumed : -1;
                System.out.printf(Locale.ROOT, "%s %d %.1f %.1f %d %d %d %d %d %d %d%n",
                        profile.name(), trial, period / 1_000_000.0, profile.queueCapacityMs(format),
                        server.sendBufferBytes, steadyP95, server.worstQueueMs, server.worstPayloadMs,
                        firstAge, recovery, server.drops.get());
            } finally {
                producer.interrupt();
                producer.join();
            }
        }
    }

    private static void produce(LiveServer server, int frames, long period, long started) {
        long deadline = System.nanoTime();
        while (!Thread.currentThread().isInterrupted()) {
            long wait = deadline - System.nanoTime();
            if (wait > 0) {
                LockSupport.parkNanos(wait);
                continue;
            }
            byte[] block = new byte[frames * LiveAudio.CHANNELS * 2];
            // Mark the first PCM frame of each test block with its trial-relative producer time.
            int mark = (int) elapsed(started);
            for (int i = 0; i < 4; i++) block[i] = (byte) (mark >> (8 * i));
            server.offer(block);
            deadline = Math.max(deadline + period, System.nanoTime() - period);
        }
    }

    private static long age(BufferedInputStream in, byte[] block, long started) throws IOException {
        if (in.readNBytes(block, 0, block.length) != block.length) throw new IOException("Stream ended mid-block");
        int mark = 0;
        for (int i = 0; i < 4; i++) mark |= (block[i] & 255) << (8 * i);
        return elapsed(started) - mark;
    }

    private static long elapsed(long started) {
        return TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started);
    }
}
