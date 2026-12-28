package com.pixelreveal.rendering;

import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.audio.ProceduralSoundGenerator;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.image.MedianCutQuantizer;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class FfmpegRenderIntegrationTest {
    @TempDir Path temp;

    @Test
    void rendersShortMp4WithAudio() throws Exception {
        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources("../res")
        );
        LocalizationService i18n = new LocalizationService();
        ImageProcessingService images = new ImageProcessingService(props, new MedianCutQuantizer());
        BufferedImage src = new BufferedImage(48, 48, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = src.createGraphics();
        g.setColor(new Color(52, 211, 153));
        g.fillOval(4, 8, 40, 32);
        g.setColor(new Color(16, 185, 129));
        g.fillRect(18, 30, 8, 12);
        g.dispose();
        var art = images.generatePixelArt(src, 12, 12, 4, Color.BLACK);

        Project project = new Project();
        project.id = "it";
        project.name = "IT";
        project.video.width = 360;
        project.video.height = 640;
        project.video.fps = 10;
        project.video.durationSeconds = 2;
        Challenge challenge = new Challenge();
        challenge.id = "c1";
        challenge.grid = art.grid();
        challenge.palette = art.palette();
        challenge.gridWidth = 12;
        challenge.gridHeight = 12;
        challenge.animation.adaptSpeedToDuration = true;
        challenge.animation.cellsPerSecond = 40;
        challenge.audio.muted = true;
        challenge.quiz.enabled = false;
        challenge.localized.put("en-US", new LocalizedChallengeContent());
        challenge.localized.get("en-US").question = "Guess?";
        challenge.localized.get("en-US").answer = "Dino";
        project.challenges.add(challenge);
        project.localized.put("en-US", new LocalizedContent());
        project.engagement.enabled = false;

        Timeline timeline = new TimelineGenerator(i18n, new EngagementRules(i18n), new PaintingOrderService())
                .generate(project, "en-US");
        assertTrue(timeline.durationMs > 0);

        Path wav = temp.resolve("a.wav");
        new AudioMixService(new ProceduralSoundGenerator(), new NarrationService(List.of(new NoOpTextToSpeechProvider())))
                .mixTimeline(timeline, wav, 40);
        assertTrue(Files.size(wav) > 1000);

        FfmpegService ffmpeg = new FfmpegService(props);
        ffmpeg.ensureAvailable();
        Path silent = temp.resolve("silent.mp4");
        FrameRenderer frames = new FrameRenderer();
        int fps = 10;
        int total = Math.min(12, Math.max(1, (int) Math.ceil(timeline.durationMs / 1000.0 * fps)));
        Process proc = ffmpeg.startFrameEncode(silent, 360, 640, fps);
        Thread drain = new Thread(() -> {
            try {
                proc.getInputStream().readAllBytes();
            } catch (Exception ignored) {
            }
        }, "ffmpeg-drain");
        drain.setDaemon(true);
        drain.start();
        try (OutputStream out = proc.getOutputStream()) {
            for (int i = 0; i < total; i++) {
                long t = (long) (i * 1000.0 / fps);
                Set<String> painted = frames.paintedAt(timeline, challenge.id, t);
                BufferedImage frame = frames.renderFrame(project, challenge, timeline, t, null, painted);
                out.write(((DataBufferByte) frame.getRaster().getDataBuffer()).getData());
            }
        }
        assertTrue(proc.waitFor(60, java.util.concurrent.TimeUnit.SECONDS), "ffmpeg encode timed out");
        assertEquals(0, proc.exitValue());
        drain.join(5_000);
        Path finalMp4 = temp.resolve("out.mp4");
        ffmpeg.combineAv(silent, wav, finalMp4);
        assertTrue(Files.size(finalMp4) > 1000);
        String probe = ffmpeg.probe(finalMp4);
        assertTrue(probe.contains("h264") || probe.contains("aac") || probe.contains("duration"));
    }
}
