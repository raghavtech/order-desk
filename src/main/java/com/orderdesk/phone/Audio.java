package com.orderdesk.phone;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Phone audio: Twilio streams 8 kHz G.711 μ-law, one byte per sample. Speech recognition wants PCM, and speech
 * comes out of the voice service as WAV at its own rate, so this converts between them.
 */
public final class Audio {
    public static final int RATE = 8000;
    private static final short[] DECODE = new short[256];

    static {
        for (int i = 0; i < 256; i++) {
            int u = ~i & 0xff;
            int sign = u & 0x80;
            int exponent = (u >> 4) & 0x07;
            int mantissa = u & 0x0f;
            int sample = ((mantissa << 3) + 0x84) << exponent;
            sample -= 0x84;
            DECODE[i] = (short) (sign != 0 ? -sample : sample);
        }
    }

    private Audio() {}

    public static short[] decode(byte[] mulaw) {
        short[] out = new short[mulaw.length];
        for (int i = 0; i < mulaw.length; i++) {
            out[i] = DECODE[mulaw[i] & 0xff];
        }
        return out;
    }

    public static byte[] encode(short[] pcm) {
        byte[] out = new byte[pcm.length];
        for (int i = 0; i < pcm.length; i++) {
            out[i] = encode(pcm[i]);
        }
        return out;
    }

    static byte encode(short s) {
        int sample = s;
        int sign = (sample >> 8) & 0x80;
        if (sign != 0) {
            sample = -sample;
        }
        sample = Math.min(sample, 32635) + 0x84;
        int exponent = 7;
        for (int mask = 0x4000; (sample & mask) == 0 && exponent > 0; mask >>= 1) {
            exponent--;
        }
        int mantissa = (sample >> (exponent + 3)) & 0x0f;
        return (byte) ~(sign | (exponent << 4) | mantissa);
    }

    /** Root mean square of 16-bit samples, 0 to 1. */
    public static double rms(short[] pcm) {
        if (pcm.length == 0) {
            return 0;
        }
        double sum = 0;
        for (short v : pcm) {
            double x = v / 32768.0;
            sum += x * x;
        }
        return Math.sqrt(sum / pcm.length);
    }

    /** A mono 16-bit WAV file. */
    public static byte[] wav(short[] pcm, int rate, int channels) {
        ByteBuffer b = ByteBuffer.allocate(44 + pcm.length * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + pcm.length * 2).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) channels).putInt(rate)
                .putInt(rate * channels * 2).putShort((short) (channels * 2)).putShort((short) 16);
        b.put("data".getBytes()).putInt(pcm.length * 2);
        for (short v : pcm) {
            b.putShort(v);
        }
        return b.array();
    }

    /** The samples of a 16-bit PCM WAV, mixed to mono, with its sample rate. */
    public record Pcm(short[] samples, int rate) {}

    public static Pcm readWav(byte[] wav) {
        ByteBuffer b = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN);
        int channels = 1;
        int rate = RATE;
        int bits = 16;
        int pos = 12;
        while (pos + 8 <= wav.length) {
            String id = new String(wav, pos, 4);
            int size = b.getInt(pos + 4);
            if (id.equals("fmt ")) {
                channels = b.getShort(pos + 10);
                rate = b.getInt(pos + 12);
                bits = b.getShort(pos + 22);
            } else if (id.equals("data")) {
                if (bits != 16) {
                    throw new IllegalArgumentException("Only 16-bit WAV is supported.");
                }
                int n = Math.min(size, wav.length - pos - 8) / 2 / channels;
                short[] out = new short[n];
                for (int i = 0; i < n; i++) {
                    int sum = 0;
                    for (int c = 0; c < channels; c++) {
                        sum += b.getShort(pos + 8 + (i * channels + c) * 2);
                    }
                    out[i] = (short) (sum / channels);
                }
                return new Pcm(out, rate);
            }
            pos += 8 + size + (size & 1);
        }
        throw new IllegalArgumentException("Not a WAV file.");
    }

    /**
     * Resamples to 8 kHz. Each output sample averages the input samples it covers, which is a rough low-pass filter
     * and enough for speech on a phone line.
     */
    public static short[] to8k(short[] pcm, int rate) {
        if (rate == RATE) {
            return pcm;
        }
        double ratio = (double) rate / RATE;
        int n = (int) (pcm.length / ratio);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            int a = (int) (i * ratio);
            int z = Math.max(a + 1, Math.min(pcm.length, (int) ((i + 1) * ratio)));
            long sum = 0;
            for (int j = a; j < z; j++) {
                sum += pcm[j];
            }
            out[i] = (short) (sum / (z - a));
        }
        return out;
    }

    /** Speech from the voice service, ready to send down the phone line. */
    public static byte[] wavToMulaw8k(byte[] wav) {
        Pcm p = readWav(wav);
        return encode(to8k(p.samples(), p.rate()));
    }

    static byte[] concat(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            out.writeBytes(p);
        }
        return out.toByteArray();
    }
}
