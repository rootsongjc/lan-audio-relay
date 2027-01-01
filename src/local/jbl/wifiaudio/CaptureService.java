package local.jbl.wifiaudio;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.pm.ServiceInfo;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public final class CaptureService extends Service {
    static final String RESULT_DATA = "projectionConsent";
    static final String STOP = "local.jbl.wifiaudio.STOP_CAPTURE";
    private static final int RATE = LiveAudio.RATE;
    private static final int CHANNELS = LiveAudio.CHANNELS;
    private static final int SECONDS = 10;
    private static final String CHANNEL = "capture";
    static volatile boolean running;
    static volatile boolean liveRunning;
    static final String PLAYER_TOKEN = "playerToken";
    static volatile long playerReady;
    static volatile String liveState = "待开始";
    static volatile String liveStatus = "Live streaming is idle.";
    static volatile String status = "No clip captured.";
    static volatile byte[] clip;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean cancelled;
    private MediaProjection projection;
    private LiveSession live;
    private BroadcastReceiver sourceMonitor;
    private final MediaProjection.Callback callback = new MediaProjection.Callback() {
        @Override public void onStop() {
            stopCapture("Android ended projection.");
        }
    };

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || STOP.equals(intent.getAction())) {
            if (running) stopCapture("Stopped by user.");
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (projection != null || cancelled) return START_NOT_STICKY;
        running = true;
        String mode = intent.getStringExtra(LiveSession.FORMAT);
        liveRunning = mode != null;
        if (liveRunning) {
            liveStatus = "Starting live playback capture…";
            liveState = "正在连接 JBL…";
            playerReady = 0;
        } else {
            clip = null;
            status = "Starting playback capture…";
        }
        try {
            Intent stop = new Intent(this, CaptureService.class).setAction(STOP);
            PendingIntent stopAction = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_IMMUTABLE);
            getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel(CHANNEL, "Playback capture", NotificationManager.IMPORTANCE_LOW));
            Notification notification = new Notification.Builder(this, CHANNEL)
                    .setContentTitle(liveRunning ? "Live phone playback to JBL" : "Capturing eligible media playback")
                    .setContentText(liveRunning ? "Streaming eligible playback to the selected renderer."
                            : "Up to 10 seconds. The clip stays on this phone until you send it.")
                    .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                    .setOngoing(true)
                    .addAction(new Notification.Action.Builder(null, liveRunning ? "Stop live stream" : "Discard and stop", stopAction).build())
                    .build();
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            watchSource(intent.getStringExtra(SourceCapture.PACKAGE));
            SourceCapture source = SourceCapture.recheck(getPackageManager(), intent);
            if (liveRunning && source.capturesUidGroup()) liveState = "正在连接 JBL（Apple Music 同 UID 应用组）…";
            @SuppressWarnings("deprecation")
            Intent consent = intent.getParcelableExtra(RESULT_DATA);
            projection = getSystemService(MediaProjectionManager.class).getMediaProjection(RESULT_OK, consent);
            if (projection == null) throw new IllegalStateException("No projection grant");
            projection.registerCallback(callback, main);
            MediaProjection granted = projection;
            if (liveRunning) {
                LiveProfile profile = intent.getBooleanExtra(LiveSession.LOW_LATENCY, false)
                        ? LiveProfile.LOW_LATENCY : LiveProfile.STABLE;
                live = new LiveSession(LiveAudio.Format.valueOf(mode), profile, message -> {
                    if (!cancelled) liveStatus = message;
                });
                LiveSession session = live;
                new Thread(() -> stream(granted, intent, session, source), "live-playback-capture").start();
            } else {
                new Thread(() -> capture(granted, intent, source), "playback-capture").start();
            }
        } catch (RuntimeException error) {
            String message = "Capture could not start: " + error.getMessage();
            if (liveRunning) {
                liveStatus = message;
                liveState = "启动失败，请查看高级诊断";
            } else status = message;
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @SuppressWarnings("deprecation")
    private void watchSource(String selectedPackage) {
        if (selectedPackage == null || selectedPackage.isEmpty()) return;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_REMOVED);
        filter.addAction(Intent.ACTION_PACKAGE_REPLACED);
        filter.addAction(Intent.ACTION_PACKAGE_CHANGED);
        filter.addDataScheme("package");
        filter.addDataSchemeSpecificPart(selectedPackage, android.os.PatternMatcher.PATTERN_LITERAL);
        BroadcastReceiver monitor = new BroadcastReceiver() {
            @Override public void onReceive(Context context, Intent intent) {
                stopCapture("来源应用已变化，捕获已停止");
            }
        };
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(monitor, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(monitor, filter);
        sourceMonitor = monitor;
    }

    private static final int RESULT_OK = android.app.Activity.RESULT_OK;

    private void capture(MediaProjection granted, Intent options, SourceCapture source) {
        AudioRecord input = null;
        byte[] result = null;
        String message;
        try {
            input = playbackRecord(granted, options);
            if (cancelled) return;
            input.startRecording();
            if (input.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING) {
                throw new IllegalStateException("AudioRecord did not start");
            }
            int bytes = RATE * CHANNELS * 2 * SECONDS;
            byte[] wav = new byte[44 + bytes];
            short[] samples = new short[2048];
            ByteBuffer pcm = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
            pcm.position(44);
            int peak = 0;
            long start = SystemClock.elapsedRealtime();
            while (!cancelled && pcm.hasRemaining() && SystemClock.elapsedRealtime() - start < 11500) {
                int count = input.read(samples, 0, Math.min(samples.length, pcm.remaining() / 2),
                        AudioRecord.READ_NON_BLOCKING);
                if (count < 0) throw new IllegalStateException("AudioRecord read error " + count);
                for (int i = 0; i < count; i++) {
                    pcm.putShort(samples[i]);
                    peak = Math.max(peak, Math.abs((int) samples[i]));
                }
                int remaining = (int) Math.ceil(pcm.remaining() / (RATE * CHANNELS * 2.0));
                if (!cancelled) status = "Capturing eligible playback… " + remaining + " s left";
                if (count == 0) SystemClock.sleep(15);
            }
            int length = (pcm.position() - 44) / (CHANNELS * 2) * (CHANNELS * 2);
            if (length == 0 || peak == 0) {
                message = "No audible samples captured. Start an eligible media source and try again.";
            } else {
                result = java.util.Arrays.copyOf(wav, 44 + length);
                LiveAudio.writeWavHeader(result, length);
                message = String.format(java.util.Locale.ROOT, "Clip ready · %.1f s · PCM peak %d/32768",
                        length / (RATE * CHANNELS * 2.0), peak);
            }
        } catch (RuntimeException error) {
            message = "Playback capture failed: " + error.getMessage();
        } finally {
            release(input);
        }
        byte[] captured = result;
        String finished = result != null && source.capturesUidGroup()
                ? "Apple Music 同 UID 应用组 · " + message : message;
        main.post(() -> {
            if (cancelled) return;
            clip = captured;
            status = finished;
            stopSelf();
        });
    }

    private AudioRecord playbackRecord(MediaProjection granted, Intent options) {
        SourceCapture source = SourceCapture.recheck(getPackageManager(), options);
        AudioPlaybackCaptureConfiguration config = source.configuration(granted);
        AudioFormat format = new AudioFormat.Builder().setSampleRate(RATE)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build();
        int minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO,
                AudioFormat.ENCODING_PCM_16BIT);
        if (minimum < 0) throw new IllegalStateException("Stereo playback capture unavailable");
        return new AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(Math.max(16384, minimum))
                .setAudioPlaybackCaptureConfig(config).build();
    }

    private void stream(MediaProjection granted, Intent options, LiveSession session, SourceCapture source) {
        AudioRecord input = null;
        String finished = "Live stream stopped.";
        try {
            if (!cancelled) {
                input = playbackRecord(granted, options);
                session.run(this, options, input, () -> {
                    if (!cancelled) playerReady = options.getLongExtra(PLAYER_TOKEN, 0);
                }, () -> {
                    if (!cancelled) liveState = source.capturesUidGroup()
                            ? "已向 JBL 发送 Apple Music 同 UID 应用组音频" : "已向 JBL 发送音频";
                });
            }
        } catch (Exception error) {
            finished = "Live stream ended: " + error.getMessage();
        } finally {
            session.close();
            release(input);
            session.awaitControl();
        }
        String result = finished;
        main.post(() -> {
            if (!cancelled) {
                liveStatus = result + "\n" + liveStatus;
                liveState = "连接已结束，请查看高级诊断";
            }
            stopSelf();
        });
    }

    private void stopCapture(String reason) {
        cancelled = true;
        if (live != null) {
            live.close();
            playerReady = 0;
            liveState = "已停止";
            liveStatus = reason + " Live stream closed.\n" + liveStatus;
        } else {
            status = reason + " Clip discarded.";
            stopSelf();
        }
    }

    private static void release(AudioRecord input) {
        if (input == null) return;
        try {
            if (input.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) input.stop();
        } catch (IllegalStateException ignored) {
            // Projection revocation may already have stopped the input.
        } finally {
            input.release();
        }
    }

    @Override public void onDestroy() {
        cancelled = true;
        if (live != null) live.close();
        if (sourceMonitor != null) unregisterReceiver(sourceMonitor);
        if (projection != null) {
            projection.unregisterCallback(callback);
            projection.stop();
        }
        stopForeground(STOP_FOREGROUND_REMOVE);
        playerReady = 0;
        liveRunning = false;
        running = false;
        super.onDestroy();
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}
