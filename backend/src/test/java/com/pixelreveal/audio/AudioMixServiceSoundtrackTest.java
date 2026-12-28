package com.pixelreveal.audio;

import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AudioMixServiceSoundtrackTest {
    @TempDir Path temp;

    private final AudioMixService mixer = new AudioMixService(new ProceduralSoundGenerator(),
            new NarrationService(List.of(new NoOpTextToSpeechProvider())));

    @Test
    void loopsSoundtrackFileOverWholeVideoWithFades() throws Exception {
        Path song = temp.resolve("song.wav");
        writeTone(song, 48_000, 2, 0.5);
        AudioSettings audio = new AudioSettings();
        audio.backgroundMusicAssetId = AudioMixService.PROCEDURAL_KIDS_BGM;
        audio.backgroundMusicFile = song.toString();
        audio.backgroundMusicVolume = 0.5;
        audio.backgroundMusicFadeInSeconds = 0.3;
        audio.backgroundMusicFadeOutSeconds = 0.5;

        float[] samples = mix(audio, 4_000);
        int rate = (int) ProceduralSoundGenerator.SAMPLE_RATE;
        assertTrue(rms(samples, 0, rate / 100) < rms(samples, rate, rate + rate / 10), "fade-in");
        assertTrue(rms(samples, 3 * rate, 3 * rate + rate / 10) > 0.1, "looped past the 0.5s source");
        assertTrue(rms(samples, 4 * rate - rate / 100, 4 * rate) < 0.05, "fade-out");
    }

    @Test
    void unreadableSoundtrackFailsInsteadOfSwappingMusic() {
        AudioSettings audio = new AudioSettings();
        audio.backgroundMusicAssetId = AudioMixService.PROCEDURAL_KIDS_BGM;
        audio.backgroundMusicFile = temp.resolve("missing.wav").toString();
        audio.backgroundMusicVolume = 0.3;
        IOException e = assertThrows(IOException.class, () -> mix(audio, 3_000));
        assertTrue(e.getMessage().contains("missing.wav"), e.getMessage());
    }

    private float[] mix(AudioSettings audio, int durationMs) throws IOException {
        Timeline timeline = new Timeline();
        timeline.durationMs = durationMs;
        Path out = temp.resolve("mix-" + System.nanoTime() + ".wav");
        mixer.mixTimeline(timeline, out, 35, audio);
        byte[] pcm = WavPcm.readPcm16Mono(out, ProceduralSoundGenerator.SAMPLE_RATE);
        ByteBuffer b = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN);
        float[] s = new float[pcm.length / 2];
        for (int i = 0; i < s.length; i++) s[i] = b.getShort() / 32768f;
        return s;
    }

    private static double rms(float[] s, int from, int to) {
        double sum = 0;
        int n = 0;
        for (int i = Math.max(0, from); i < Math.min(s.length, to); i++, n++) sum += s[i] * s[i];
        return n == 0 ? 0 : Math.sqrt(sum / n);
    }

    private static void writeTone(Path out, int rate, int channels, double seconds) throws IOException {
        int frames = (int) (rate * seconds);
        int dataLen = frames * channels * 2;
        ByteBuffer b = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN);
        b.putInt(0x46464952).putInt(36 + dataLen).putInt(0x45564157);
        b.putInt(0x20746d66).putInt(16).putShort((short) 1).putShort((short) channels)
                .putInt(rate).putInt(rate * channels * 2).putShort((short) (channels * 2)).putShort((short) 16);
        b.putInt(0x61746164).putInt(dataLen);
        for (int i = 0; i < frames; i++) {
            short v = (short) (Math.sin(i * 2 * Math.PI * 330 / rate) * 30_000);
            for (int c = 0; c < channels; c++) b.putShort(v);
        }
        Files.write(out, b.array());
    }
}
