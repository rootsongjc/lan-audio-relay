package local.jbl.wifiaudio;

import java.net.InetAddress;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.List;

final class LiveFixture {
    public static void main(String[] args) throws Exception {
        LiveAudio.Format format = LiveAudio.Format.valueOf(args[0]);
        LiveProfile profile = LiveProfile.valueOf(args[3]);
        byte[] reference = Files.readAllBytes(Paths.get(args[2]));
        List<byte[]> blocks = new ArrayList<>();
        if (format == LiveAudio.Format.WAV) {
            int bytes = profile.framesPerBlock(format) * LiveAudio.CHANNELS * 2;
            for (int offset = 0; offset + bytes <= reference.length; offset += bytes) {
                blocks.add(Arrays.copyOfRange(reference, offset, offset + bytes));
            }
        } else {
            ByteBuffer input = ByteBuffer.wrap(reference);
            for (int offset = 0; offset < reference.length;) {
                int size = ((reference[offset + 3] & 3) << 11)
                        | ((reference[offset + 4] & 255) << 3) | ((reference[offset + 5] & 224) >> 5);
                blocks.add(LiveAudio.adts(input, offset + 7, size - 7));
                offset += size;
            }
        }
        long period = TimeUnit.SECONDS.toNanos(profile.framesPerBlock(format)) / LiveAudio.RATE;
        InetAddress local = InetAddress.getByName("127.0.0.1");
        LiveTiming timing = new LiveTiming();
        if (timing.elapsedMs(LiveTiming.Event.GET) != -1) throw new AssertionError("GET already recorded");
        try (LiveServer server = new LiveServer(local, InetAddress.getByName(args[1]), format, timing, profile)) {
            server.start();
            Thread producer = new Thread(() -> {
                long deadline = System.nanoTime();
                int index = 0;
                while (!Thread.currentThread().isInterrupted()) {
                    long wait = deadline - System.nanoTime();
                    if (wait > 0) {
                        LockSupport.parkNanos(wait);
                        continue;
                    }
                    server.offer(blocks.get(index));
                    index = (index + 1) % blocks.size();
                    deadline = Math.max(deadline + period, System.nanoTime() - period);
                }
            }, "fixture-producer");
            producer.start();
            System.out.println(server.url());
            try {
                System.in.read();
                if (local.getHostAddress().equals(args[1])) {
                    long get = timing.elapsedMs(LiveTiming.Event.GET);
                    long write = timing.elapsedMs(LiveTiming.Event.WRITE);
                    if (get < 0 || write < get || server.bytes.get() == 0 || server.sendBufferBytes <= 0
                            || server.lastPayloadMs > server.worstPayloadMs) {
                        throw new AssertionError(timing.summary());
                    }
                } else if (timing.elapsedMs(LiveTiming.Event.GET) != -1) {
                    throw new AssertionError("Unauthorized GET was timed");
                }
            } finally {
                producer.interrupt();
            }
        }
    }
}
