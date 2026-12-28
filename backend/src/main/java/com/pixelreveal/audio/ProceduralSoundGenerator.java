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
    public static final float SAMPLE_RATE = 48000f;
    private final Map<String, byte[]> cache = new ConcurrentHashMap<>();

    public byte[] generatePcm(SoundType type, double pitch, double volume, long seed) {
        String key = type + ":" + round(pitch, 2) + ":" + round(volume, 2) + ":" + (seed % 97);
        return cache.computeIfAbsent(key, k -> synthesize(type, pitch, volume, seed));
    }

    public void writeWav(Path path, byte[] pcm) throws IOException {
        Files.createDirectories(path.getParent());
        Files.write(path, wrapWav(pcm));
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

    /** Soft looping kids bed music for the full timeline. */
    public byte[] generateKidsBgm(double durationSec, double volume) {
        return loopBed(kidsBgmLoop(8.0, Math.max(0, Math.min(0.35, volume)), 11L), durationSec);
    }

    /**
     * Cheerful original Christmas instrumental (~110 BPM): soft piano arpeggio, sleigh-bell accents,
     * chime sparkles, and light percussion. No copyrighted melodies.
     */
    public byte[] generateChristmasBgm(double durationSec, double volume) {
        return loopBed(christmasBgmLoop(8.727, Math.max(0, Math.min(0.35, volume)), 2024L), durationSec);
    }

    /** Short Christmas SFX one-shots used when seasonal WAV files are absent. */
    public byte[] generateChristmasSfx(String role, double pitch, double volume, long seed) {
        double p = Math.max(0.5, Math.min(2.0, pitch));
        double v = Math.max(0, Math.min(1, volume));
        String r = role == null ? "" : role.toLowerCase(java.util.Locale.ROOT);
        return switch (r) {
            case "quiz", "quiz-clue", "clue" -> softChord(new double[]{784 * p, 988 * p, 1175 * p}, 0.55, v * 0.5, seed);
            case "color-completion", "complete" -> softChord(new double[]{523 * p, 659 * p, 784 * p, 1047 * p}, 0.6, v * 0.52, seed);
            case "countdown", "tick" -> sleighBell(0.14, p, v * 0.55, seed);
            case "celebration", "fanfare" -> christmasFanfare(p, v * 0.55);
            case "final-reveal", "reveal" -> magicSparkle(p, v * 0.5, seed);
            case "confetti" -> softNoise(0.35, v * 0.28, seed);
            default -> softChord(new double[]{659 * p, 784 * p}, 0.4, v * 0.45, seed);
        };
    }

    private byte[] loopBed(byte[] loop, double durationSec) {
        int total = Math.max(1, (int) (SAMPLE_RATE * durationSec));
        byte[] out = new byte[total * 2];
        int loopSamples = Math.max(1, loop.length / 2);
        for (int i = 0; i < total; i++) {
            double edge = 1.0;
            if (i < SAMPLE_RATE * 0.4) edge = i / (SAMPLE_RATE * 0.4);
            if (i > total - SAMPLE_RATE * 0.6) edge = Math.max(0, (total - i) / (SAMPLE_RATE * 0.6));
            int src = (i % loopSamples) * 2;
            short s = (short) ((loop[src] & 0xFF) | ((loop[src + 1] & 0xFF) << 8));
            short faded = (short) (s * edge);
            out[i * 2] = (byte) (faded & 0xFF);
            out[i * 2 + 1] = (byte) ((faded >> 8) & 0xFF);
        }
        return out;
    }

    private byte[] synthesize(SoundType type, double pitch, double volume, long seed) {
        double p = Math.max(0.5, Math.min(2.0, pitch));
        double v = Math.max(0, Math.min(1, volume));
        return switch (type) {
            case BUBBLE_POP -> softPluck(680 * p, 0.10, v * 0.48, seed);
            case SOFT_CLICK -> softNoise(0.03, v * 0.25, seed);
            case WATER_DROP -> softPluck(560 * p, 0.14, v * 0.5, seed);
            case WOODEN_TAP -> softNoise(0.035, v * 0.35, seed);
            case SOFT_PLUCK -> softPluck(480 * p, 0.16, v * 0.5, seed);
            case DIGITAL_BLIP -> softPluck(920 * p, 0.07, v * 0.35, seed);
            case PAINTING -> softPluck(360 * p, 0.09, v * 0.3, seed);
            case SOFT_PERCUSSION -> softNoise(0.045, v * 0.3, seed);
            case CRYSTAL_CHIME -> softChord(new double[]{880 * p, 1320 * p}, 0.45, v * 0.45, seed);
            case COLOR_COMPLETE -> softChord(new double[]{523 * p, 659 * p, 784 * p}, 0.5, v * 0.5, seed);
            case CELEBRATION -> softChord(new double[]{523 * p, 659 * p, 784 * p, 987 * p}, 0.9, v * 0.55, seed);
            case KIDS_BGM -> kidsBgmLoop(2.0, v, seed);
            case MAGIC_SPARKLE -> magicSparkle(p, v * 0.5, seed);
            case VICTORY_FANFARE -> victoryFanfare(p, v * 0.55);
            case CLOCK_TICK -> clockTick(p, v * 0.7, seed);
        };
    }

    /** Short clock-tick for the “3, 2, 1” beats. */
    private byte[] clockTick(double p, double volume, long seed) {
        double duration = 0.12;
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        java.util.Random rnd = new java.util.Random(seed);
        double freq = 1450 * p;
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double env = Math.exp(-t * 42) * Math.min(1, t / 0.004);
            double click = Math.sin(2 * Math.PI * freq * t) * 0.55
                    + Math.sin(2 * Math.PI * freq * 2.3 * t) * 0.2
                    + (rnd.nextDouble() * 2 - 1) * 0.12 * Math.exp(-t * 80);
            writeSample(pcm, i, click * env * volume);
        }
        return pcm;
    }

    /** Rising bell arpeggio with a shimmering noise tail (~1.6 s): the pixel-to-original transformation. */
    private byte[] magicSparkle(double p, double volume, long seed) {
        double duration = 1.6;
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        double[] notes = {1046.5, 1318.5, 1568.0, 2093.0, 2637.0, 3136.0};
        java.util.Random rnd = new java.util.Random(seed);
        double[] sparkleAt = new double[14];
        for (int i = 0; i < sparkleAt.length; i++) sparkleAt[i] = 0.15 + rnd.nextDouble() * 1.1;
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double sample = 0;
            for (int k = 0; k < notes.length; k++) {
                double start = k * 0.09;
                if (t < start) continue;
                double lt = t - start;
                double env = Math.min(1, lt / 0.004) * Math.exp(-lt * 3.2);
                double f = notes[k] * p;
                sample += (Math.sin(2 * Math.PI * f * lt) + 0.3 * Math.sin(2 * Math.PI * f * 2.76 * lt)) * env * 0.22;
            }
            for (double at : sparkleAt) {
                if (t < at || t > at + 0.12) continue;
                double lt = t - at;
                sample += Math.sin(2 * Math.PI * 4186 * p * lt) * Math.exp(-lt * 40) * 0.12;
            }
            double fadeOut = Math.min(1, (duration - t) / 0.25);
            writeSample(pcm, i, sample * volume * fadeOut);
        }
        return pcm;
    }

    /** Bright C-major arpeggio into a held chord with gentle vibrato (~2.3 s). */
    private byte[] victoryFanfare(double p, double volume) {
        double duration = 2.3;
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        double[][] hits = {{0.00, 523.25}, {0.14, 659.25}, {0.28, 783.99}, {0.42, 1046.5}};
        double[] chord = {523.25, 659.25, 783.99, 1046.5};
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double sample = 0;
            for (double[] h : hits) {
                if (t < h[0] || t > h[0] + 0.3) continue;
                double lt = t - h[0];
                sample += brass(h[1] * p, lt, 0) * Math.min(1, lt / 0.015) * Math.exp(-lt * 6) * 0.35;
            }
            if (t >= 0.56) {
                double lt = t - 0.56;
                double env = Math.min(1, lt / 0.05) * Math.min(1, (duration - t) / 0.6);
                for (double f : chord) sample += brass(f * p, lt, 5.5) * env * 0.17;
            }
            writeSample(pcm, i, sample * volume);
        }
        return pcm;
    }

    /** A few odd/even harmonics with optional vibrato: a soft, toy-brass timbre. */
    private static double brass(double f, double t, double vibratoHz) {
        double vib = vibratoHz > 0 ? 1 + 0.004 * Math.sin(2 * Math.PI * vibratoHz * t) : 1;
        double ph = 2 * Math.PI * f * vib * t;
        return Math.sin(ph) + 0.5 * Math.sin(2 * ph) + 0.28 * Math.sin(3 * ph) + 0.12 * Math.sin(4 * ph);
    }

    private byte[] softPluck(double freq, double duration, double volume, long seed) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        java.util.Random rnd = new java.util.Random(seed);
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double env = Math.exp(-t * 14) * (1 - Math.min(1, t / duration * 0.08));
            double sample = Math.sin(2 * Math.PI * freq * t) * 0.7
                    + Math.sin(2 * Math.PI * freq * 2.01 * t) * 0.18
                    + (rnd.nextDouble() * 2 - 1) * 0.015;
            sample *= env * volume;
            writeSample(pcm, i, sample);
        }
        return pcm;
    }

    private byte[] softNoise(double duration, double volume, long seed) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        java.util.Random rnd = new java.util.Random(seed);
        for (int i = 0; i < n; i++) {
            double env = Math.exp(-i / (SAMPLE_RATE * duration / 3.5));
            double sample = (rnd.nextDouble() * 2 - 1) * env * volume;
            writeSample(pcm, i, sample);
        }
        return pcm;
    }

    private byte[] softChord(double[] freqs, double duration, double volume, long seed) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double attack = Math.min(1, t / 0.02);
            double env = attack * Math.exp(-t * 2.2);
            double sample = 0;
            for (double f : freqs) {
                sample += Math.sin(2 * Math.PI * f * t);
            }
            sample = sample / freqs.length * env * volume;
            writeSample(pcm, i, sample);
        }
        return pcm;
    }

    private byte[] kidsBgmLoop(double duration, double volume, long seed) {
        // Soft C-major lullaby-ish phrase (not a frantic toy beep loop).
        double[] melody = {
                523.25, 587.33, 659.25, 587.33,
                523.25, 392.00, 440.00, 523.25,
                659.25, 698.46, 783.99, 659.25,
                587.33, 523.25, 440.00, 392.00
        };
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        double noteDur = duration / melody.length;
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            int noteIdx = Math.min(melody.length - 1, (int) (t / noteDur));
            double localT = t - noteIdx * noteDur;
            double freq = melody[noteIdx];
            double env = Math.sin(Math.PI * Math.min(1.0, localT / noteDur));
            double pad = Math.sin(2 * Math.PI * 130.81 * t) * 0.04; // soft C3 pad
            double sample = Math.sin(2 * Math.PI * freq * localT) * 0.42
                    + Math.sin(2 * Math.PI * freq * 2 * localT) * 0.08
                    + pad;
            sample *= env * volume;
            writeSample(pcm, i, sample);
        }
        return pcm;
    }

    /**
     * ~16 beats at 110 BPM in C major: piano arpeggio + soft pad + sparse sleigh bells + chimes.
     * Original material only — not based on any commercial Christmas recording.
     */
    private byte[] christmasBgmLoop(double duration, double volume, long seed) {
        // Eighth-note arpeggio tones (C major / F / G / C).
        double[] melody = {
                523.25, 659.25, 783.99, 1046.50,
                523.25, 698.46, 880.00, 1046.50,
                587.33, 739.99, 880.00, 1174.66,
                523.25, 659.25, 783.99, 987.77
        };
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        double noteDur = duration / melody.length;
        java.util.Random rnd = new java.util.Random(seed);
        double[] bellAt = new double[8];
        for (int i = 0; i < bellAt.length; i++) bellAt[i] = (i * 2 + (i % 2)) * noteDur;
        double[] chimeAt = {noteDur * 3.5, noteDur * 7.5, noteDur * 11.5, noteDur * 15.2};
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            int noteIdx = Math.min(melody.length - 1, (int) (t / noteDur));
            double localT = t - noteIdx * noteDur;
            double freq = melody[noteIdx];
            double env = Math.min(1, localT / 0.01) * Math.exp(-localT * 4.5);
            // Soft piano-ish tone + octave.
            double sample = Math.sin(2 * Math.PI * freq * localT) * 0.34
                    + Math.sin(2 * Math.PI * freq * 2.003 * localT) * 0.12
                    + Math.sin(2 * Math.PI * freq * 3.01 * localT) * 0.04;
            sample *= env;
            // Warm low pad.
            sample += Math.sin(2 * Math.PI * 130.81 * t) * 0.035
                    + Math.sin(2 * Math.PI * 196.00 * t) * 0.02;
            // Sleigh-bell accents on selected beats.
            for (double at : bellAt) {
                if (t < at || t > at + 0.12) continue;
                double lt = t - at;
                double click = Math.sin(2 * Math.PI * 4200 * lt) * Math.exp(-lt * 55)
                        + (rnd.nextDouble() * 2 - 1) * 0.35 * Math.exp(-lt * 40);
                sample += click * 0.09;
            }
            // Magical chime sparkles.
            for (double at : chimeAt) {
                if (t < at || t > at + 0.35) continue;
                double lt = t - at;
                sample += Math.sin(2 * Math.PI * 2093 * lt) * Math.exp(-lt * 6) * 0.07
                        + Math.sin(2 * Math.PI * 3136 * lt) * Math.exp(-lt * 8) * 0.04;
            }
            // Soft playful percussion (brush noise) every other bar.
            if ((noteIdx % 4) == 0 && localT < 0.04) {
                sample += (rnd.nextDouble() * 2 - 1) * 0.03 * Math.exp(-localT * 80);
            }
            writeSample(pcm, i, sample * volume);
        }
        return pcm;
    }

    private byte[] sleighBell(double duration, double pitch, double volume, long seed) {
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        java.util.Random rnd = new java.util.Random(seed);
        double f = 3800 * pitch;
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double env = Math.exp(-t * 38) * Math.min(1, t / 0.002);
            double sample = Math.sin(2 * Math.PI * f * t) * 0.45
                    + Math.sin(2 * Math.PI * f * 1.37 * t) * 0.2
                    + (rnd.nextDouble() * 2 - 1) * 0.35 * Math.exp(-t * 50);
            writeSample(pcm, i, sample * env * volume);
        }
        return pcm;
    }

    private byte[] christmasFanfare(double p, double volume) {
        double duration = 2.1;
        int n = (int) (SAMPLE_RATE * duration);
        byte[] pcm = new byte[n * 2];
        double[][] hits = {{0.00, 523.25}, {0.16, 659.25}, {0.32, 783.99}, {0.48, 1046.5}};
        for (int i = 0; i < n; i++) {
            double t = i / SAMPLE_RATE;
            double sample = 0;
            for (double[] h : hits) {
                if (t < h[0] || t > h[0] + 0.35) continue;
                double lt = t - h[0];
                sample += brass(h[1] * p, lt, 4.0) * Math.min(1, lt / 0.012) * Math.exp(-lt * 5) * 0.28;
            }
            if (t >= 0.55) {
                double lt = t - 0.55;
                double env = Math.min(1, lt / 0.04) * Math.min(1, (duration - t) / 0.5);
                for (double f : new double[]{523.25, 659.25, 783.99, 1046.5}) {
                    sample += brass(f * p, lt, 5.0) * env * 0.12;
                }
                // Soft bell sparkle on the held chord.
                sample += Math.sin(2 * Math.PI * 2093 * p * lt) * Math.exp(-lt * 3) * env * 0.06;
            }
            writeSample(pcm, i, sample * volume);
        }
        return pcm;
    }

    private void writeSample(byte[] pcm, int i, double sample) {
        short val = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, sample * Short.MAX_VALUE));
        pcm[i * 2] = (byte) (val & 0xFF);
        pcm[i * 2 + 1] = (byte) ((val >> 8) & 0xFF);
    }

    private double round(double v, int places) {
        double m = Math.pow(10, places);
        return Math.round(v * m) / m;
    }
}
