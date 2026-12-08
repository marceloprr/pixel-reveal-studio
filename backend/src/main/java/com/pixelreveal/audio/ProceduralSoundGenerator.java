package com.pixelreveal.audio;

import com.pixelreveal.project.model.ProjectModels.SoundType;
import org.springframework.stereotype.Service;

import javax.sound.sampled.AudioFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Service
public class ProceduralSoundGenerator {
    public static final float SAMPLE_RATE = 44100f;
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();

    public byte[] generatePcm(SoundType type, double pitch, double volume, long seed) {
        String key = type + ":" + round(pitch, 2) + ":" + round(volume, 2) + ":" + (seed % 97);
        return cache.computeIfAbsent(key, k -> synthesize(type, pitch, volume, seed));
    }

    public void writeWav(Path path, byte[] pcm) throws IOException {
        Files.createDirectories(path.getParent());
        byte[] wav = wrapWav(pcm);
        Files.write(path, wav);
    }

    public byte[] wrapWav(byte[] pcm) {
        ByteBuffer header = ByteBuffer.allocate(44);
        header.order(ByteOrder.LITTLE_ENDIAN);
        header.put("RIFF".getBytes());
        header.putInt(36 + pcm.length);
        header.put("WAVE".getBytes());
        header.put("fmt ".getBytes());
        header.putInt(16);
        header.putShort((short) 1);
        header.putShort((short) 1);
        header.putInt((int) SAMPLE_RATE);
        header.putInt((int) SAMPLE_RATE * 2);
        header.putShort((short) 2);
        header.putShort((short) 16);
        header.put("data".getBytes());
        header.putInt(pcm.length);
        ByteArrayOutputStream out = new ByteArrayOutputStream(44 + pcm.length);
        out.writeBytes(header.array());
        out.writeBytes(pcm);
        return out.toByteArray();
    }

    public AudioFormat format() {
        return new AudioFormat(SAMPLE_RATE, 16, 1, true, false);
    }

    private byte[] synthesize(SoundType type, double pitch, double volume, long seed) {
        double p = Math.max(0.5, Math.min(2.0, pitch));
        double v = Math.max(0, Math.min(1, volume));
        return switch (type) {
            case BUBBLE_POP -> toneBurst(880 * p, 0.08, v, 0.002, seed, true);
            case SOFT_CLICK -> noiseClick(0.025, v * 0.6, seed);
            case WATER_DROP -> toneBurst(620 * p, 0.12, v, 0.01, seed, true);
            case WOODEN_TAP -> noiseClick(0.04, v * 0.8, seed);
            case SOFT_PLUCK -> toneBurst(520 * p, 0.18, v, 0.005, seed, true);
            case DIGITAL_BLIP -> toneBurst(1100 * p, 0.06, v, 0.001, seed, false);
            case PAINTING -> toneBurst(340 * p, 0.1, v * 0.7, 0.02, seed, true);
            case SOFT_PERCUSSION -> noiseClick(0.05, v * 0.7, seed);
            case CRYSTAL_CHIME -> chord(new double[]{880 * p, 1320 * p, 1760 * p}, 0.35, v, seed);
            case COLOR_COMPLETE -> chord(new double[]{523 * p, 659 * p, 784 * p}, 0.4, v, seed);
            case CELEBRATION -> chord(new double[]{523 * p, 659 * p, 784 * p, 1046 * p}, 0.8, v, seed);
        };
    }

    private byte[] toneBurst(double freq, double duration, double volume, double noise, long seed, boolean decay) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        java.util.Random rnd = new java.util.Random(seed);
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double env = decay ? Math.exp(-t * 18) : (i < n * 0.1 ? i / (n * 0.1) : Math.exp(-(t - duration * 0.1) * 12));
            double sample = Math.sin(2 * Math.PI * freq * t) * env;
            sample += (rnd.nextDouble() * 2 - 1) * noise * env;
            short val = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample * volume * Short.MAX_VALUE));
            pcm[i * 2] = (byte) (val & 0xFF);
            pcm[i * 2 + 1] = (byte) ((val >> 8) & 0xFF);
        }
        return pcm;
    }

    private byte[] noiseClick(double duration, double volume, long seed) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        java.util.Random rnd = new java.util.Random(seed);
        for (int i = 0; i < n; i++) {
            double env = Math.exp(-i / (SAMPLE_RATE * duration / 4));
            double sample = (rnd.nextDouble() * 2 - 1) * env;
            short val = (short) (sample * volume * Short.MAX_VALUE);
            pcm[i * 2] = (byte) (val & 0xFF);
            pcm[i * 2 + 1] = (byte) ((val >> 8) & 0xFF);
        }
        return pcm;
    }

    private byte[] chord(double[] freqs, double duration, double volume, long seed) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double env = Math.exp(-t * 2.5) * (1 - Math.min(1, t / duration * 0.1));
            double sample = 0;
            for (double f : freqs) {
                sample += Math.sin(2 * Math.PI * f * t);
            }
            sample = sample / freqs.length * env;
            short val = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample * volume * Short.MAX_VALUE));
            pcm[i * 2] = (byte) (val & 0xFF);
            pcm[i * 2 + 1] = (byte) ((val >> 8) & 0xFF);
        }
        return pcm;
    }

    private double round(double v, int places) {
        double m = Math.pow(10, places);
        return Math.round(v * m) / m;
    }
}
