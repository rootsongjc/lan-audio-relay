package local.jbl.wifiaudio;

enum LiveProfile {
    STABLE("Stable", 1024, 24, 24, 16384, 8),
    LOW_LATENCY("Low latency", 256, 8, 4, 4096, 3);

    final String label;
    final int sendBufferBytes;
    final int idlePollMs;
    private final int wavFrames;
    private final int wavBlocks;
    private final int aacBlocks;

    LiveProfile(String label, int wavFrames, int wavBlocks, int aacBlocks, int sendBufferBytes, int idlePollMs) {
        this.label = label;
        this.wavFrames = wavFrames;
        this.wavBlocks = wavBlocks;
        this.aacBlocks = aacBlocks;
        this.sendBufferBytes = sendBufferBytes;
        this.idlePollMs = idlePollMs;
    }

    int framesPerBlock(LiveAudio.Format format) {
        return format == LiveAudio.Format.WAV ? wavFrames : 1024;
    }

    int queueCapacity(LiveAudio.Format format) {
        return format == LiveAudio.Format.WAV ? wavBlocks : aacBlocks;
    }

    double queueCapacityMs(LiveAudio.Format format) {
        return framesPerBlock(format) * queueCapacity(format) * 1000.0 / LiveAudio.RATE;
    }
}
