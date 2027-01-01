package local.jbl.wifiaudio;

import android.content.Context;
import android.content.Intent;
import android.media.AudioRecord;
import android.media.AudioManager;
import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.function.Consumer;

final class LiveSession {
    static final String FORMAT = "liveFormat";
    static final String LOW_LATENCY = "lowLatency";
    private final CountDownLatch stopping = new CountDownLatch(1);
    private final LiveAudio.Format format;
    private final LiveProfile profile;
    private final LiveTiming timing = new LiveTiming();
    private final Consumer<String> status;
    private volatile String transport = "Preparing DLNA";
    private volatile IOException controlError;
    private volatile boolean playAccepted;
    private LiveServer server;
    private Thread controller;

    LiveSession(LiveAudio.Format format, LiveProfile profile, Consumer<String> status) {
        this.format = format;
        this.profile = profile;
        this.status = status;
    }

    void run(Context context, Intent options, AudioRecord record, Runnable recording, Runnable forwarding)
            throws Exception {
        Dlna.Renderer target = Dlna.liveTarget(context, options);
        try (LiveServer host = new LiveServer(target.wifi.address, target.ip, format, timing, profile)) {
            synchronized (this) {
                if (stopped()) return;
                server = host;
                host.start();
            }
            try (Aac aac = format == LiveAudio.Format.AAC ? new Aac() : null) {
                if (stopped()) return;
                record.startRecording();
                if (record.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                    throw new IOException("AudioRecord did not start");
                }
                timing.mark(LiveTiming.Event.RECORD);
                controller = new Thread(() -> control(target, host), "live-avtransport");
                controller.start();
                recording.run();
                pump(record, host, aac, context.getSystemService(AudioManager.class), forwarding);
            }
        } finally {
            close();
        }
    }

    private void pump(AudioRecord record, LiveServer host, Aac aac, AudioManager audio, Runnable forwarding)
            throws IOException {
        short[] samples = new short[profile.framesPerBlock(format) * LiveAudio.CHANNELS];
        int peak = 0;
        int bufferMs = record.getBufferSizeInFrames() * 1000 / LiveAudio.RATE;
        long reportAt = 0;
        boolean reportedForwarding = false;
        while (!stopped()) {
            IOException failure = controlError;
            if (failure != null) throw failure;
            if (host.idleFor(30000)) throw new IOException(transport + ". No live HTTP audio bytes for 30 s. " + host.event);
            host.expireStalledClient(8000);

            int maxSamples = samples.length;
            if (aac != null) maxSamples = Math.min(maxSamples, aac.maxSamples(host));
            int count = maxSamples == 0 ? 0 : record.read(samples, 0, maxSamples, AudioRecord.READ_NON_BLOCKING);
            if (count < 0) throw new IOException("AudioRecord read error " + count);
            if (count > 0) {
                timing.mark(LiveTiming.Event.PCM);
                for (int i = 0; i < count; i++) peak = Math.max(peak, Math.abs((int) samples[i]));
                if (peak >= 64) timing.mark(LiveTiming.Event.SIGNAL);
                if (aac == null) {
                    ByteBuffer pcm = ByteBuffer.allocate(count * 2).order(ByteOrder.LITTLE_ENDIAN);
                    for (int i = 0; i < count; i++) pcm.putShort(samples[i]);
                    host.offer(pcm.array());
                } else {
                    aac.submit(samples, count);
                }
            } else {
                SystemClock.sleep(profile.idlePollMs);
            }

            if (!reportedForwarding && playAccepted && host.bytes.get() > 0) {
                reportedForwarding = true;
                forwarding.run();
            }

            long now = SystemClock.elapsedRealtime();
            if (now >= reportAt) {
                status.accept(String.format(Locale.ROOT,
                        "%s · %s · %s\n%s · GET %d · %d KiB written · %d blocks dropped"
                                + "\nRecent PCM peak %d/32768 · media volume index %d%s"
                                + "\nQueue before write (ms) %d latest / %d max · %.0f ms capacity"
                                + "\nHTTP enqueue → write return (ms) %d latest / %d max · send buffer %d B"
                                + "\nAudioRecord buffer capacity %d ms\n%s",
                        transport, format, profile.label, host.event, host.gets, host.bytes.get() / 1024, host.drops.get(), peak,
                        audio.getStreamVolume(AudioManager.STREAM_MUSIC),
                        audio.isStreamMute(AudioManager.STREAM_MUSIC) ? " (muted)" : "",
                        host.lastQueueMs, host.worstQueueMs, profile.queueCapacityMs(format),
                        host.lastPayloadMs, host.worstPayloadMs, host.sendBufferBytes,
                        bufferMs, timing.summary()));
                reportAt = now + 1000;
                peak = 0;
            }
        }
    }

    private void control(Dlna.Renderer target, LiveServer host) {
        boolean attemptedPlay = false;
        String action = "SetAVTransportURI";
        try {
            if (stopped()) return;
            transport = "Sending " + action;
            timing.mark(LiveTiming.Event.SET);
            Dlna.setUri(target, host.url(), "Live phone playback", format.mime);
            timing.mark(LiveTiming.Event.SET_OK);
            if (stopped()) return;
            action = "Play";
            attemptedPlay = true;
            transport = "URI accepted; sending Play";
            timing.mark(LiveTiming.Event.PLAY);
            Dlna.play(target);
            timing.mark(LiveTiming.Event.PLAY_OK);
            playAccepted = true;
            transport = "URI and Play accepted";
            stopping.await();
        } catch (IOException error) {
            controlError = new IOException(action + " failed: " + error.getMessage(), error);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        } finally {
            if (attemptedPlay) {
                try {
                    Dlna.stop(target);
                } catch (IOException ignored) {
                    // Closing the live socket stops the flow even when AVTransport Stop is rejected.
                }
            }
        }
    }

    private boolean stopped() { return stopping.getCount() == 0; }

    void awaitControl() {
        if (controller == null) return;
        try {
            controller.join(8500);
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
        }
    }

    synchronized void close() {
        if (server != null) server.close();
        stopping.countDown();
    }

    private static final class Aac implements AutoCloseable {
        private final MediaCodec codec;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private int input = -1;
        private ByteBuffer pcm;
        private long samplesQueued;

        Aac() throws IOException {
            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            try {
                MediaFormat config = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,
                        LiveAudio.RATE, LiveAudio.CHANNELS);
                config.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                config.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
                codec.configure(config, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                codec.start();
            } catch (RuntimeException error) {
                codec.release();
                throw error;
            }
        }

        int maxSamples(LiveServer host) {
            for (int i = 0; i < 24; i++) {
                int output = codec.dequeueOutputBuffer(info, 0);
                if (output == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat result = codec.getOutputFormat();
                    if (result.getInteger(MediaFormat.KEY_SAMPLE_RATE) != LiveAudio.RATE
                            || result.getInteger(MediaFormat.KEY_CHANNEL_COUNT) != LiveAudio.CHANNELS) {
                        throw new IllegalStateException("AAC encoder changed sample rate or channel count");
                    }
                    continue;
                }
                if (output < 0) break;
                try {
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        host.offer(LiveAudio.adts(codec.getOutputBuffer(output), info.offset, info.size));
                    }
                } finally {
                    codec.releaseOutputBuffer(output, false);
                }
            }
            if (input < 0) {
                input = codec.dequeueInputBuffer(0);
                if (input < 0) return 0;
                pcm = codec.getInputBuffer(input).order(ByteOrder.LITTLE_ENDIAN);
                pcm.clear();
            }
            return (pcm.remaining() / (2 * LiveAudio.CHANNELS)) * LiveAudio.CHANNELS;
        }

        void submit(short[] samples, int count) {
            for (int i = 0; i < count; i++) pcm.putShort(samples[i]);
            long timestamp = samplesQueued * 1000000L / (LiveAudio.RATE * LiveAudio.CHANNELS);
            codec.queueInputBuffer(input, 0, count * 2, timestamp, 0);
            samplesQueued += count;
            input = -1;
        }

        @Override public void close() { codec.release(); }
    }
}
