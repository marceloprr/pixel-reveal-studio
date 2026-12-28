package com.pixelreveal.audio;

import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AudioMixServiceNarrationTest {
    static final int RATE = (int) ProceduralSoundGenerator.SAMPLE_RATE;
    static final double MUSIC_HZ = 220;
    static final double VOICE_HZ = 1000;

    @TempDir Path temp;

    @Test
    void ducksMusicUnderLocalNarrationAndRestoresItSmoothly() throws Exception {
        Path library = temp.resolve("narration");
        writeTone(library.resolve("en-US/common/question.wav"), 48_000, VOICE_HZ, 1.0, 0.25);
        writeTone(library.resolve("en-US/lion/answer.wav"), 48_000, VOICE_HZ, 0.6, 0.25);
        Path song = temp.resolve("song.wav");
        writeTone(song, 48_000, MUSIC_HZ, 1.0, 0.9);

        AudioSettings audio = new AudioSettings();
        audio.backgroundMusicFile = song.toString();
        audio.backgroundMusicVolume = 0.2;
        audio.narrationEnabled = true;
        audio.narrationSource = NarrationLibrary.SOURCE_LOCAL;
        audio.narrationLibraryDir = library.toString();
        audio.narrationProjectKey = "lion";

        Timeline timeline = new Timeline();
        timeline.language = "en-US";
        timeline.durationMs = 6_000;
        timeline.events.add(narration(1_000, "common/question.wav", 1_000));
        timeline.events.add(narration(1_500, "lion/answer.wav", 600)); // overlaps on purpose: must wait

        AudioMixService mixer = new AudioMixService(new ProceduralSoundGenerator(),
                new NarrationService(List.of(new NoOpTextToSpeechProvider())), new NarrationLibrary(library));
        float[] s = mix(mixer, timeline, audio);

        double musicBefore = magnitude(s, 0.40, 0.80, MUSIC_HZ);
        double musicDuring = magnitude(s, 1.30, 1.80, MUSIC_HZ);
        double voiceDuring = magnitude(s, 1.30, 1.80, VOICE_HZ);
        double musicAfter = magnitude(s, 4.00, 4.50, MUSIC_HZ);
        assertTrue(musicDuring < musicBefore * 0.4, "music ducked: " + musicDuring + " vs " + musicBefore);
        assertTrue(voiceDuring > musicDuring * 2, "voice clearly louder than music: " + voiceDuring + " vs " + musicDuring);
        assertEquals(musicBefore, musicAfter, musicBefore * 0.1, "music restored after narration");

        // Second clip (requested at 1.5 s) waits for the first to finish instead of stacking on it.
        assertEquals(voiceDuring, magnitude(s, 1.55, 1.95, VOICE_HZ), voiceDuring * 0.15, "only one voice at a time");
        assertTrue(magnitude(s, 2.10, 2.50, VOICE_HZ) > voiceDuring * 0.5, "second clip plays after the first");
        assertTrue(magnitude(s, 2.70, 2.95, VOICE_HZ) < voiceDuring * 0.1, "nothing left past both clips");

        // Ramp: no hard step in the music gain right before the clip.
        double rampMid = magnitude(s, 0.93, 0.97, MUSIC_HZ);
        assertTrue(rampMid < musicBefore * 0.95 && rampMid > musicDuring * 1.05, "smooth attack " + rampMid);

        float peak = 0;
        for (float v : s) peak = Math.max(peak, Math.abs(v));
        assertTrue(peak <= AudioMixService.LIMIT_CEILING + 0.01f, "no clipping, peak=" + peak);
    }

    @Test
    void limiterOnlyTouchesPeaks() {
        float[] x = new float[RATE];
        for (int i = 0; i < x.length; i++) x[i] = 0.3f * (float) Math.sin(i * 0.05);
        x[RATE / 2] = 1.8f;
        float quietBefore = x[1000];
        AudioMixService.limit(x, 0.89f);
        assertEquals(quietBefore, x[1000], 1e-6, "quiet material untouched");
        assertTrue(Math.abs(x[RATE / 2]) <= 0.8901f, "peak limited");
    }

    private static TimelineEvent narration(long at, String clip, long durationMs) {
        TimelineEvent e = new TimelineEvent();
        e.id = clip;
        e.type = EventType.NARRATION_PLAYED;
        e.timestampMs = at;
        e.durationMs = durationMs;
        e.language = "en-US";
        e.audio.put("narrationClip", clip);
        return e;
    }

    private float[] mix(AudioMixService mixer, Timeline timeline, AudioSettings audio) throws IOException {
        Path out = temp.resolve("mix.wav");
        mixer.mixTimeline(timeline, out, 35, audio);
        byte[] pcm = WavPcm.readPcm16Mono(out, RATE);
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        float[] s = new float[pcm.length / 2];
        for (int i = 0; i < s.length; i++) s[i] = b.getShort() / 32768f;
        return s;
    }

    /** Amplitude of {@code hz} over [from, to) seconds (single-bin DFT). */
    private static double magnitude(float[] s, double from, double to, double hz) {
        int a = (int) (from * RATE);
        int z = Math.min(s.length, (int) (to * RATE));
        double re = 0;
        double im = 0;
        for (int i = a; i < z; i++) {
            double ph = 2 * Math.PI * hz * i / RATE;
            re += s[i] * Math.cos(ph);
            im += s[i] * Math.sin(ph);
        }
        return 2 * Math.hypot(re, im) / Math.max(1, z - a);
    }

    private static void writeTone(Path out, int rate, double hz, double seconds, double amp) throws IOException {
        Files.createDirectories(out.getParent());
        int frames = (int) (rate * seconds);
        ByteBuffer b = ByteBuffer.allocate(44 + frames * 2).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + frames * 2).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(rate).putInt(rate * 2).putShort((short) 2).putShort((short) 16);
        b.putInt(0x61746164).putInt(frames * 2);
        for (int i = 0; i < frames; i++) b.putShort((short) (Math.sin(i * 2 * Math.PI * hz / rate) * amp * 32767));
        Files.write(out, b.array());
    }
}
