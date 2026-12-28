package com.pixelreveal.rendering;

import com.pixelreveal.config.AppProperties;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.image.MedianCutQuantizer;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.project.model.ProjectModels.*;
import com.pixelreveal.timeline.PaintingOrderService;
import com.pixelreveal.timeline.TimelineGenerator;
import com.pixelreveal.timeline.TimelineModels.EventType;
import com.pixelreveal.timeline.TimelineModels.Timeline;
import com.pixelreveal.timeline.TimelineModels.TimelineEvent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Generates redesigned-layout sample frames + a 1080×1920 MP4 for visual validation.
 */
class VideoLayoutSampleRenderTest {
    @TempDir Path temp;

    @Test
    void rendersKidsGameLayoutSamplesAndShortMp4() throws Exception {
        Path outDir = Path.of("target", "layout-samples");
        Files.createDirectories(outDir);

        AppProperties props = new AppProperties(
                new AppProperties.Storage(temp.toString()),
                new AppProperties.Ffmpeg("ffmpeg", "ffprobe"),
                new AppProperties.Rendering(1, 10, 30),
                new AppProperties.Limits(128, 8, 32, 20, 600, 4096),
                new AppProperties.Resources("../res")
        );
        LocalizationService i18n = new LocalizationService();
        ImageProcessingService images = new ImageProcessingService(props, new MedianCutQuantizer());

        BufferedImage src = loadOrCreateDinosaurArt();
        var art = images.generatePixelArt(src, 32, 32, 8, new Color(255, 251, 235));

        Project project = new Project();
        project.id = "layout-sample";
        project.name = "Kids Layout Sample";
        project.audience = Audience.MADE_FOR_KIDS;
        project.video.width = 1080;
        project.video.height = 1920;
        project.video.fps = 30;
        project.video.durationSeconds = 12;
        project.video.gridScale = 0.90;
        project.video.backgroundColor = "#28C7FA";
        project.video.showPalette = true;
        project.video.showProgressBar = true;
        project.engagement.enabled = true;
        project.engagement.messages.put("en-US", "Did you get it right?");

        Challenge challenge = new Challenge();
        challenge.id = "c1";
        challenge.name = "Guess the Dinosaur";
        challenge.grid = art.grid();
        challenge.palette = art.palette();
        challenge.gridWidth = 32;
        challenge.gridHeight = 32;
        challenge.animation.adaptSpeedToDuration = true;
        challenge.animation.cellsPerSecond = 40;
        challenge.quiz.enabled = true;
        challenge.quiz.paintDuringMessage = true;
        challenge.quiz.countdownSeconds = 1;
        LocalizedChallengeContent en = new LocalizedChallengeContent();
        en.question = "Any guesses?";
        en.answer = "It's a dinosaur!";
        en.congratulations = "Great Job!";
        en.countdownMessage = "Last chance!";
        challenge.localized.put("en-US", en);
        project.challenges.add(challenge);

        LocalizedContent loc = new LocalizedContent();
        loc.intro = "Let's Play!";
        loc.engagementMessage = "Did you get it right?";
        project.localized.put("en-US", loc);

        Timeline timeline = new TimelineGenerator(i18n, new EngagementRules(i18n), new PaintingOrderService())
                .generate(project, "en-US");
        assertTrue(timeline.durationMs > 0);

        FrameRenderer frames = new FrameRenderer();
        long[] sampleTimes = pickSampleTimes(timeline);
        String[] labels = {"01-initial", "02-painting", "03-quiz-clue", "04-reveal", "05-celebration-outro"};
        for (int i = 0; i < sampleTimes.length; i++) {
            long t = sampleTimes[i];
            Challenge c = frames.challengeAt(project, timeline, t);
            Set<String> painted = frames.paintedAt(timeline, c.id, t);
            BufferedImage frame = frames.renderFrame(project, c, timeline, t, null, painted);
            assertEquals(1080, frame.getWidth());
            assertEquals(1920, frame.getHeight());
            Path png = outDir.resolve(labels[i] + ".png");
            ImageIO.write(frame, "PNG", png.toFile());
            assertTrue(Files.size(png) > 10_000);
        }

        // Short silent 1080×1920 MP4 for visual comparison (keyframe stroll through the sample times).
        FfmpegService ffmpeg = new FfmpegService(props);
        ffmpeg.ensureAvailable();
        Path silent = outDir.resolve("kids-layout-sample-1080x1920.mp4");
        int fps = 10;
        int holdFrames = 8;
        Process proc = ffmpeg.startFrameEncode(silent, 1080, 1920, fps);
        Thread drain = new Thread(() -> {
            try {
                proc.getInputStream().readAllBytes();
            } catch (Exception ignored) {
                // Drain FFmpeg stdout/stderr to avoid pipe deadlock.
            }
        }, "ffmpeg-drain");
        drain.setDaemon(true);
        drain.start();
        try (OutputStream out = proc.getOutputStream()) {
            for (long t : sampleTimes) {
                Challenge c = frames.challengeAt(project, timeline, t);
                Set<String> painted = frames.paintedAt(timeline, c.id, t);
                BufferedImage frame = frames.renderFrame(project, c, timeline, t, null, painted);
                byte[] bytes = ((DataBufferByte) frame.getRaster().getDataBuffer()).getData();
                for (int i = 0; i < holdFrames; i++) {
                    out.write(bytes);
                }
            }
            out.flush();
        }
        assertEquals(0, proc.waitFor());
        drain.join(5_000);
        assertTrue(Files.size(silent) > 50_000);
        String probe = ffmpeg.probe(silent);
        assertTrue(probe.contains("1920") || probe.contains("1080") || probe.contains("h264"));
    }

    private long[] pickSampleTimes(Timeline timeline) {
        long initial = 800;
        long painting = timeline.durationMs / 3;
        long clue = painting;
        long reveal = timeline.durationMs - 2_000;
        long outro = Math.max(0, timeline.durationMs - 400);
        int paintEvents = 0;
        int paintTotal = 0;
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.CELL_PAINTED) paintTotal++;
        }
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.QUESTION_DISPLAYED) initial = e.timestampMs + Math.min(400, e.durationMs / 2);
            if (e.type == EventType.CELL_PAINTED) {
                paintEvents++;
                if (paintTotal > 0 && paintEvents == Math.max(1, paintTotal * 45 / 100)) {
                    painting = e.timestampMs;
                }
            }
            if (e.type == EventType.QUIZ_MESSAGE_DISPLAYED || e.type == EventType.COUNTDOWN_STARTED) {
                clue = e.timestampMs + 200;
            }
            if (e.type == EventType.ANSWER_DISPLAYED) reveal = e.timestampMs + 300;
            if (e.type == EventType.ENGAGEMENT_DISPLAYED || e.type == EventType.OUTRO_STARTED || e.type == EventType.CELEBRATION_STARTED) {
                outro = e.timestampMs + 200;
            }
        }
        return new long[]{initial, painting, clue, reveal, outro};
    }

    private BufferedImage loadOrCreateDinosaurArt() throws Exception {
        Path sample = Path.of("samples", "dinosaur.png");
        if (Files.exists(sample)) {
            return ImageIO.read(sample.toFile());
        }
        BufferedImage src = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = src.createGraphics();
        g.setColor(new Color(0x4C, 0xAF, 0x50));
        g.fillOval(8, 16, 40, 28);
        g.setColor(new Color(0x2E, 0x7D, 0x32));
        g.fillRect(18, 40, 10, 14);
        g.fillRect(34, 40, 10, 14);
        g.setColor(new Color(0x81, 0xC7, 0x84));
        g.fillOval(36, 8, 18, 16);
        g.dispose();
        return src;
    }
}
