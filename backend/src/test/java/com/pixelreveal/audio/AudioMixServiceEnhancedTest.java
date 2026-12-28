package com.pixelreveal.audio;

import com.pixelreveal.config.AppProperties;
import com.pixelreveal.narration.NarrationLibrary;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.project.model.ProjectModels.AudioSettings;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class AudioMixServiceEnhancedTest {

    private static void writeTone(Path file, double freqHz, int durationMs, double amp) throws Exception {
        int sr = 48_000;
        int n = sr * durationMs / 1000;
        int dataBytes = n * 2;
        ByteBuffer buf = ByteBuffer.allocate(44 + dataBytes).order(ByteOrder.LITTLE_ENDIAN);
        buf.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes());
        buf.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1)
                .putInt(sr).putInt(sr * 2).putShort((short) 2).putShort((short) 16);
        buf.put("data".getBytes()).putInt(dataBytes);
        for (int i = 0; i < n; i++) {
            short v = (short) Math.round(amp * 32767 * Math.sin(2 * Math.PI * freqHz * i / sr));
            buf.putShort(v);
        }
        Files.createDirectories(file.getParent());
        Files.write(file, buf.array());
    }

    @Test
    void paintingSfxAvoidsConsecutiveIdenticalVariationsAndIsDeterministic(@TempDir Path temp) throws Exception {
        Path resRoot = temp.resolve("res");
        Path pack = resRoot.resolve("audio/sfx/painting");
        writeTone(pack.resolve("bubble-pop-01.wav"), 320, 80, 0.5);
        writeTone(pack.resolve("bubble-pop-03.wav"), 480, 80, 0.5);
        writeTone(pack.resolve("bubble-pop-04.wav"), 640, 80, 0.5);

        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.resolve("data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 5, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString())
        );
        LocalSfxLibrary sfx = new LocalSfxLibrary(props);

        Path last = null;
        StringBuilder seq1 = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            var hit = sfx.samplePacksAvoiding(List.of("bubble-pop"), last, 0.06, 0.10, 42L + i, true).orElseThrow();
            if (last != null) {
                assertNotEquals(last, hit.sourceFile(), "Consecutive identical painting sound selected at step " + i);
            }
            last = hit.sourceFile();
            seq1.append(hit.sourceFile().getFileName()).append(',');
        }

        // Same seed sequence produces identical deterministic selection
        last = null;
        StringBuilder seq2 = new StringBuilder();
        for (int i = 0; i < 20; i++) {
            var hit = sfx.samplePacksAvoiding(List.of("bubble-pop"), last, 0.06, 0.10, 42L + i, true).orElseThrow();
            last = hit.sourceFile();
            seq2.append(hit.sourceFile().getFileName()).append(',');
        }
        assertEquals(seq1.toString(), seq2.toString());
    }

    @Test
    void smoothDuckingReducesMusicDuringNarrationWithoutClipping(@TempDir Path temp) throws Exception {
        Path resRoot = temp.resolve("res");
        Path bgm = resRoot.resolve("audio/music/theme.wav");
        Path voice = resRoot.resolve("audio/narration/en-US/common/lets-reveal.wav");
        writeTone(bgm, 220, 4000, 0.8);
        writeTone(voice, 660, 1000, 0.7);

        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.resolve("data").toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 5, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources(resRoot.toString())
        );

        Timeline tl = new Timeline();
        tl.language = "en-US";
        tl.durationMs = 4000;
        TimelineEvent narr = new TimelineEvent();
        narr.type = EventType.QUIZ_MESSAGE_DISPLAYED;
        narr.timestampMs = 1500;
        narr.durationMs = 1200;
        narr.audio.put("narrationClip", "common/lets-reveal.wav");
        narr.audio.put("narrationGain", 1.0);
        tl.events.add(narr);

        AudioSettings settings = new AudioSettings();
        settings.backgroundMusicFile = bgm.toString();
        settings.backgroundMusicVolume = 0.20;
        settings.backgroundMusicFadeInSeconds = 0.0;
        settings.backgroundMusicFadeOutSeconds = 0.0;
        settings.narrationEnabled = true;
        settings.narrationSource = "local";
        settings.narrationLibraryDir = resRoot.resolve("audio/narration").toString();
        settings.narrationVolume = 1.0;
        settings.narrationDuckLevel = 0.35; // 20% -> 7%
        settings.duckAttackMs = 100;
        settings.duckReleaseMs = 350;

        AudioMixService mix = new AudioMixService(
                new ProceduralSoundGenerator(),
                new NarrationService(List.of(new NoOpTextToSpeechProvider())),
                new NarrationLibrary(resRoot.resolve("audio/narration")),
                new LocalSfxLibrary(props));

        Path out = temp.resolve("mix.wav");
        mix.mixTimeline(tl, out, 75, settings);
        assertTrue(Files.isRegularFile(out));

        float[][] stereo = WavPcm.readStereo(out, 48_000);
        double peak = 0;
        for (float v : stereo[0]) peak = Math.max(peak, Math.abs(v));
        for (float v : stereo[1]) peak = Math.max(peak, Math.abs(v));
        assertTrue(peak > 0.05 && peak <= 0.99, "Expected clear non-clipping mix, peak=" + peak);
    }
}
