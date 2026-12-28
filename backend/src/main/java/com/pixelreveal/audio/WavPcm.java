package com.pixelreveal.audio;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;

/** Minimal WAV reader for 16-bit PCM mono/stereo files. */
public final class WavPcm {
    private WavPcm() {}

    /** Header-only check that {@code wav} is a 16-bit PCM mono/stereo WAV readable by {@link #readPcm16Mono}. */
    public static void requirePcm16(Path wav) throws IOException {
        byte[] head;
        try (var in = Files.newInputStream(wav)) {
            head = in.readNBytes(64 * 1024);
        }
        if (head.length < 44) throw new IOException("WAV too small");
        ByteBuffer buf = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getInt() != 0x46464952) throw new IOException("Not a RIFF/WAV file");
        buf.getInt();
        if (buf.getInt() != 0x45564157) throw new IOException("Not a WAVE file");
        while (buf.remaining() >= 8) {
            int chunkId = buf.getInt();
            int chunkSize = buf.getInt();
            if (chunkId == 0x20746d66) { // fmt
                if (buf.remaining() < 16) break;
                short audioFormat = buf.getShort();
                short channels = buf.getShort();
                buf.getInt();
                buf.getInt();
                buf.getShort();
                short bits = buf.getShort();
                if (audioFormat != 1 || bits != 16) throw new IOException("Only 16-bit PCM WAV is supported");
                if (channels != 1 && channels != 2) throw new IOException("Unsupported channel count: " + channels);
                return;
            }
            if (chunkSize < 0 || chunkSize > buf.remaining()) break;
            buf.position(buf.position() + chunkSize);
        }
        throw new IOException("WAV fmt chunk not found");
    }

    /** Both channels as floats in -1..1 ({@code [0]} left, {@code [1]} right; mono is duplicated), resampled. */
    public static float[][] readStereo(Path wav, float targetSampleRate) throws IOException {
        byte[] data = Files.readAllBytes(wav);
        if (data.length < 44) throw new IOException("WAV too small");
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getInt() != 0x46464952) throw new IOException("Not RIFF");
        buf.getInt();
        if (buf.getInt() != 0x45564157) throw new IOException("Not WAVE");
        int audioFormat = 0, channels = 0, sampleRate = 0, bits = 0;
        int dataPos = -1, dataLen = 0;
        while (buf.remaining() >= 8) {
            int id = buf.getInt();
            int size = buf.getInt();
            if (size < 0) throw new IOException("Corrupt chunk size");
            if (id == 0x20746d66) {
                int start = buf.position();
                audioFormat = buf.getShort();
                channels = buf.getShort();
                sampleRate = buf.getInt();
                buf.getInt();
                buf.getShort();
                bits = buf.getShort();
                buf.position(Math.min(buf.limit(), start + size + (size & 1)));
            } else if (id == 0x61746164) {
                dataPos = buf.position();
                dataLen = Math.min(size, buf.remaining());
                break;
            } else {
                buf.position(Math.min(buf.limit(), buf.position() + size + (size & 1)));
            }
        }
        if (dataPos < 0) throw new IOException("No data chunk");
        if (audioFormat != 1 || bits != 16) throw new IOException("Only 16-bit PCM WAV is supported");
        if (channels != 1 && channels != 2) throw new IOException("Unsupported channel count: " + channels);
        if (sampleRate <= 0) throw new IOException("Invalid sample rate");
        int frames = dataLen / (2 * channels);
        float[][] out = new float[2][frames];
        for (int i = 0; i < frames; i++) {
            int pos = dataPos + i * 2 * channels;
            float l = buf.getShort(pos) / 32768f;
            float r = channels == 2 ? buf.getShort(pos + 2) / 32768f : l;
            out[0][i] = l;
            out[1][i] = r;
        }
        if (Math.abs(sampleRate - targetSampleRate) < 1) return out;
        return new float[][]{resample(out[0], sampleRate, targetSampleRate), resample(out[1], sampleRate, targetSampleRate)};
    }

    private static float[] resample(float[] src, int fromRate, float toRate) {
        int to = Math.max(1, (int) Math.round(src.length * (toRate / fromRate)));
        float[] out = new float[to];
        for (int i = 0; i < to; i++) {
            double pos = i * (fromRate / (double) toRate);
            int i0 = Math.min(src.length - 1, (int) pos);
            int i1 = Math.min(src.length - 1, i0 + 1);
            double frac = pos - i0;
            out[i] = (float) (src[i0] * (1 - frac) + src[i1] * frac);
        }
        return out;
    }

    public static byte[] readPcm16Mono(Path wav, float targetSampleRate) throws IOException {
        byte[] data = Files.readAllBytes(wav);
        if (data.length < 44) throw new IOException("WAV too small");
        ByteBuffer buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN);
        if (buf.getInt() != 0x46464952) throw new IOException("Not RIFF"); // RIFF
        buf.getInt();
        if (buf.getInt() != 0x45564157) throw new IOException("Not WAVE"); // WAVE

        short audioFormat = 0;
        short channels = 1;
        int sampleRate = (int) targetSampleRate;
        short bitsPerSample = 16;
        byte[] pcm = null;

        while (buf.remaining() >= 8) {
            int chunkId = buf.getInt();
            int chunkSize = buf.getInt();
            if (chunkId == 0x20746d66) { // fmt
                audioFormat = buf.getShort();
                channels = buf.getShort();
                sampleRate = buf.getInt();
                buf.getInt(); // byte rate
                buf.getShort(); // block align
                bitsPerSample = buf.getShort();
                int consumed = 16;
                if (chunkSize > consumed) {
                    buf.position(buf.position() + (chunkSize - consumed));
                }
            } else if (chunkId == 0x61746164) { // data
                pcm = new byte[chunkSize];
                buf.get(pcm);
                break;
            } else {
                buf.position(Math.min(buf.limit(), buf.position() + chunkSize));
            }
        }
        if (pcm == null) throw new IOException("No data chunk");
        if (audioFormat != 1 || bitsPerSample != 16) throw new IOException("Only PCM16 supported");

        // Downmix stereo → mono
        if (channels == 2) {
            ByteBuffer in = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
            byte[] mono = new byte[pcm.length / 2];
            ByteBuffer out = ByteBuffer.wrap(mono).order(ByteOrder.LITTLE_ENDIAN);
            while (in.remaining() >= 4) {
                short l = in.getShort();
                short r = in.getShort();
                out.putShort((short) ((l + r) / 2));
            }
            pcm = mono;
        } else if (channels != 1) {
            throw new IOException("Unsupported channel count: " + channels);
        }

        if (Math.abs(sampleRate - targetSampleRate) < 1) {
            return pcm;
        }
        return resample(pcm, sampleRate, targetSampleRate);
    }

    private static byte[] resample(byte[] pcm, int fromRate, float toRate) {
        int fromSamples = pcm.length / 2;
        int toSamples = Math.max(1, (int) Math.round(fromSamples * (toRate / fromRate)));
        byte[] out = new byte[toSamples * 2];
        ByteBuffer src = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        ByteBuffer dst = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < toSamples; i++) {
            double pos = i * (fromRate / (double) toRate);
            int i0 = Math.min(fromSamples - 1, (int) pos);
            int i1 = Math.min(fromSamples - 1, i0 + 1);
            double frac = pos - i0;
            double v = src.getShort(i0 * 2) * (1 - frac) + src.getShort(i1 * 2) * frac;
            dst.putShort((short) Math.round(v));
        }
        return out;
    }
}
