package local.jbl.wifiaudio;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

final class LiveAudio {
    static final int RATE = 44100;
    static final int CHANNELS = 2;

    enum Format {
        WAV("audio/wav", ".wav"), AAC("audio/aac", ".aac");

        final String mime;
        final String suffix;

        Format(String mime, String suffix) {
            this.mime = mime;
            this.suffix = suffix;
        }

        byte[] preamble() {
            if (this != WAV) return new byte[0];
            byte[] header = new byte[44];
            writeWavHeader(header, -1);
            return header;
        }
    }

    static void writeWavHeader(byte[] wav, int length) {
        ByteBuffer header = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(0x46464952).putInt(length == -1 ? -1 : 36 + length).putInt(0x45564157);
        header.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) CHANNELS);
        header.putInt(RATE).putInt(RATE * CHANNELS * 2).putShort((short) (CHANNELS * 2)).putShort((short) 16);
        header.putInt(0x61746164).putInt(length);
    }

    static byte[] adts(ByteBuffer aac, int offset, int size) {
        int frameSize = size + 7;
        if (size <= 0 || offset < 0 || size > aac.limit() - offset || frameSize > 8191) {
            throw new IllegalArgumentException("Invalid AAC frame size");
        }
        byte[] frame = new byte[frameSize];
        frame[0] = (byte) 0xff;
        frame[1] = (byte) 0xf1;  // MPEG-4, no CRC.
        frame[2] = (byte) ((1 << 6) | (4 << 2) | (CHANNELS >> 2)); // AAC-LC, 44.1 kHz.
        frame[3] = (byte) (((CHANNELS & 3) << 6) | (frameSize >> 11));
        frame[4] = (byte) (frameSize >> 3);
        frame[5] = (byte) (((frameSize & 7) << 5) | 0x1f);
        frame[6] = (byte) 0xfc;  // Variable bitrate fullness, one AAC frame.
        ByteBuffer payload = aac.duplicate();
        payload.position(offset);
        payload.get(frame, 7, size);
        return frame;
    }
}
