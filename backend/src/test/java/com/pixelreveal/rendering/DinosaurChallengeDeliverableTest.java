package com.pixelreveal.rendering;

import com.pixelreveal.audio.AudioMixService;
import com.pixelreveal.audio.ProceduralSoundGenerator;
import com.pixelreveal.config.AppProperties;
import com.pixelreveal.engagement.EngagementRules;
import com.pixelreveal.image.ImageProcessingService;
import com.pixelreveal.image.MedianCutQuantizer;
import com.pixelreveal.image.SampleArtGenerator;
import com.pixelreveal.localization.LocalizationService;
import com.pixelreveal.narration.NarrationService;
import com.pixelreveal.narration.NoOpTextToSpeechProvider;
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
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Offline deliverable render for the kids-quality dinosaur short (EN + PT + contact sheet).
 */
class DinosaurChallengeDeliverableTest {
    @TempDir Path temp;

    @Test
    void rendersDinosaurChallengeDeliverables() throws Exception {
        Path outDir = Path.of("..", "samples", "dinosaur-challenge").toAbsolutePath().normalize();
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
        BufferedImage src = new SampleArtGenerator().dinosaur();
        var art = images.generatePixelArt(src, 48, 48, 8, new Color(255, 251, 235));
        assertTrue(art.grid().cells.stream().anyMatch(c -> c.paintable));
        assertTrue(art.grid().cells.stream().anyMatch(c -> !c.paintable));

        Project project = buildProject(art.grid(), art.palette());
        TimelineGenerator timelines = new TimelineGenerator(i18n, new EngagementRules(i18n), new PaintingOrderService());
        FrameRenderer frames = new FrameRenderer();
        FfmpegService ffmpeg = new FfmpegService(props);
        ffmpeg.ensureAvailable();
        AudioMixService audio = new AudioMixService(
                new ProceduralSoundGenerator(),
                new NarrationService(List.of(new NoOpTextToSpeechProvider())));

        Path enMp4 = renderLanguage(project, timelines, frames, ffmpeg, audio, "en-US",
                temp.resolve("Dinosaur_Challenge-en-US.mp4"));
        Path ptMp4 = renderLanguage(project, timelines, frames, ffmpeg, audio, "pt-BR",
                temp.resolve("Dinosaur_Challenge-pt-BR.mp4"));

        Files.copy(enMp4, outDir.resolve("Dinosaur_Challenge-en-US.mp4"), StandardCopyOption.REPLACE_EXISTING);
        Files.copy(ptMp4, outDir.resolve("Dinosaur_Challenge-pt-BR.mp4"), StandardCopyOption.REPLACE_EXISTING);

        Timeline enTimeline = timelines.generate(project, "en-US");
        Path contact = outDir.resolve("Dinosaur_Challenge-ContactSheet.png");
        writeContactSheet(frames, project, enTimeline, contact);
        assertTrue(Files.size(contact) > 50_000);

        for (Path mp4 : List.of(outDir.resolve("Dinosaur_Challenge-en-US.mp4"), outDir.resolve("Dinosaur_Challenge-pt-BR.mp4"))) {
            String probe = ffmpeg.probe(mp4);
            Files.writeString(mp4.resolveSibling(mp4.getFileName() + ".ffprobe.json"), probe);
            assertTrue(probe.contains("1080"), probe);
            assertTrue(probe.contains("1920"), probe);
            assertTrue(probe.contains("h264") || probe.contains("aac"), probe);
            assertTrue(Files.size(mp4) > 200_000);
        }

        // Prefer ~25s; allow modest overrun for quiz readability.
        assertTrue(enTimeline.durationMs >= 20_000 && enTimeline.durationMs <= 27_000,
                "unexpected duration " + enTimeline.durationMs);
        long firstPaint = enTimeline.events.stream()
                .filter(e -> e.type == EventType.CELL_PAINTED)
                .mapToLong(e -> e.timestampMs)
                .min().orElse(Long.MAX_VALUE);
        assertTrue(firstPaint <= 1_200, "painting should start within ~1s, was " + firstPaint);
        assertTrue(enTimeline.events.stream().anyMatch(e -> e.type == EventType.ANSWER_DISPLAYED));
        assertTrue(enTimeline.events.stream().anyMatch(e -> e.type == EventType.CELEBRATION_STARTED));
    }

    private Path renderLanguage(Project project, TimelineGenerator timelines, FrameRenderer frames,
                                FfmpegService ffmpeg, AudioMixService audio, String language, Path outMp4)
            throws Exception {
        Timeline timeline = timelines.generate(project, language);
        Challenge challenge = project.challenges.getFirst();
        Path wav = temp.resolve(language + ".wav");
        audio.mixTimeline(timeline, wav, challenge.audio.throttleMs, challenge.audio);

        Path silent = temp.resolve(language + "-silent.mp4");
        int fps = project.video.fps;
        int totalFrames = Math.max(1, (int) Math.ceil(timeline.durationMs / 1000.0 * fps));
        Process proc = ffmpeg.startFrameEncode(silent, project.video.width, project.video.height, fps);
        Thread drain = new Thread(() -> {
            try {
                proc.getInputStream().readAllBytes();
            } catch (Exception ignored) {
            }
        }, "ffmpeg-drain-" + language);
        drain.setDaemon(true);
        drain.start();
        try (OutputStream out = proc.getOutputStream()) {
            for (int i = 0; i < totalFrames; i++) {
                long t = (long) (i * 1000.0 / fps);
                Set<String> painted = frames.paintedAt(timeline, challenge.id, t);
                BufferedImage frame = frames.renderFrame(project, challenge, timeline, t, null, painted);
                out.write(((DataBufferByte) frame.getRaster().getDataBuffer()).getData());
            }
            out.flush();
        }
        assertTrue(proc.waitFor(600, java.util.concurrent.TimeUnit.SECONDS));
        assertEquals(0, proc.exitValue());
        drain.join(10_000);
        ffmpeg.combineAv(silent, wav, outMp4);
        return outMp4;
    }

    private void writeContactSheet(FrameRenderer frames, Project project, Timeline timeline, Path out)
            throws Exception {
        List<Long> times = sampleTimes(timeline);
        String[] labels = {
                "Initial", "1s", "25%", "50%", "75%",
                "Countdown", "Complete", "Reveal", "Celebrate", "Outro"
        };
        int cols = 5;
        int rows = 2;
        int thumbW = 216;
        int thumbH = 384;
        int pad = 12;
        int labelH = 28;
        BufferedImage sheet = new BufferedImage(
                cols * (thumbW + pad) + pad,
                rows * (thumbH + labelH + pad) + pad,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = sheet.createGraphics();
        g.setColor(new Color(0x0F, 0x17, 0x2A));
        g.fillRect(0, 0, sheet.getWidth(), sheet.getHeight());
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
        g.setFont(new Font("SansSerif", Font.BOLD, 16));
        Challenge challenge = project.challenges.getFirst();
        for (int i = 0; i < times.size() && i < labels.length; i++) {
            long t = times.get(i);
            Set<String> painted = frames.paintedAt(timeline, challenge.id, t);
            BufferedImage frame = frames.renderFrame(project, challenge, timeline, t, null, painted);
            int col = i % cols;
            int row = i / cols;
            int x = pad + col * (thumbW + pad);
            int y = pad + row * (thumbH + labelH + pad);
            g.drawImage(frame, x, y, thumbW, thumbH, null);
            g.setColor(Color.WHITE);
            g.drawString(labels[i] + " @" + (t / 1000.0) + "s", x, y + thumbH + 20);
        }
        g.dispose();
        ImageIO.write(sheet, "PNG", out.toFile());
    }

    private List<Long> sampleTimes(Timeline timeline) {
        long paintStart = 0;
        long paintEnd = timeline.durationMs;
        int paintTotal = 0;
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.CELL_PAINTED) {
                if (paintTotal == 0) paintStart = e.timestampMs;
                paintEnd = e.timestampMs;
                paintTotal++;
            }
        }
        long t25 = paintStart;
        long t50 = paintStart;
        long t75 = paintStart;
        int seen = 0;
        for (TimelineEvent e : timeline.events) {
            if (e.type != EventType.CELL_PAINTED) continue;
            seen++;
            if (seen == Math.max(1, paintTotal * 25 / 100)) t25 = e.timestampMs;
            if (seen == Math.max(1, paintTotal * 50 / 100)) t50 = e.timestampMs;
            if (seen == Math.max(1, paintTotal * 75 / 100)) t75 = e.timestampMs;
        }
        long countdown = paintEnd;
        long reveal = timeline.durationMs - 2_000;
        long celebrate = timeline.durationMs - 1_200;
        long outro = Math.max(0, timeline.durationMs - 400);
        for (TimelineEvent e : timeline.events) {
            if (e.type == EventType.COUNTDOWN_STARTED) countdown = e.timestampMs + 200;
            if (e.type == EventType.ANSWER_DISPLAYED) reveal = e.timestampMs + 400;
            if (e.type == EventType.CELEBRATION_STARTED) celebrate = e.timestampMs + 300;
            if (e.type == EventType.OUTRO_STARTED || e.type == EventType.ENGAGEMENT_DISPLAYED) {
                outro = e.timestampMs + 200;
            }
        }
        List<Long> times = new ArrayList<>();
        times.add(200L);
        times.add(1_000L);
        times.add(t25);
        times.add(t50);
        times.add(t75);
        times.add(countdown);
        times.add(paintEnd + 100);
        times.add(reveal);
        times.add(celebrate);
        times.add(outro);
        return times;
    }

    private Project buildProject(PixelGrid grid, ColorPalette palette) {
        Project project = new Project();
        project.id = "dinosaur-challenge";
        project.name = "Dinosaur Challenge";
        project.audience = Audience.MADE_FOR_KIDS;
        project.video.width = 1080;
        project.video.height = 1920;
        project.video.fps = 30;
        project.video.durationSeconds = 25;
        project.video.gridScale = 0.94;
        project.video.backgroundColor = "#28C7FA";
        project.video.uncoloredBackground = "#F8FAFC";
        project.video.numberColor = "#475569";
        project.video.gridBorderColor = "#94A3B8";
        project.video.showPalette = true;
        project.video.showProgressBar = true;
        project.video.showNumbers = true;
        project.video.showGrid = true;
        project.engagement.enabled = true;
        project.engagement.messages.put("en-US", "Did you get it right?");
        project.engagement.messages.put("pt-BR", "Você acertou?");

        Challenge challenge = new Challenge();
        challenge.id = "c1";
        challenge.name = "Guess the Dinosaur";
        challenge.grid = grid;
        challenge.palette = palette;
        challenge.gridWidth = 48;
        challenge.gridHeight = 48;
        challenge.animation.style = AnimationStyle.POP;
        challenge.animation.sequence = PaintSequence.ENGAGEMENT_REVEAL;
        challenge.animation.adaptSpeedToDuration = true;
        challenge.animation.cellsPerSecond = 28;
        challenge.animation.cellDurationMs = 140;
        challenge.animation.randomWithinColorGroup = true;
        challenge.audio.soundType = SoundType.BUBBLE_POP;
        challenge.audio.pitchVariation = 0.14;
        challenge.audio.volumeVariation = 0.06;
        challenge.audio.backgroundMusicAssetId = "procedural-kids";
        challenge.audio.backgroundMusicVolume = 0.14;
        challenge.audio.volume = 0.42;
        challenge.audio.narrationEnabled = false;
        challenge.audio.throttleMs = 85;
        challenge.quiz.enabled = true;
        challenge.quiz.paintDuringMessage = false;
        challenge.quiz.pauseDurationMs = 1100;
        challenge.quiz.countdownSeconds = 2;
        challenge.quiz.milestonePercents = List.of(25, 50, 75);

        LocalizedChallengeContent en = new LocalizedChallengeContent();
        en.question = "What animal is hiding?";
        en.answer = "It's a dinosaur!";
        en.congratulations = "Great Job!";
        en.countdownMessage = "Last chance!";
        en.clueTexts = List.of("Any guesses?", "Look closely!", "Almost there!");
        challenge.localized.put("en-US", en);

        LocalizedChallengeContent pt = new LocalizedChallengeContent();
        pt.question = "Que animal está escondido?";
        pt.answer = "É um dinossauro!";
        pt.congratulations = "Parabéns!";
        pt.countdownMessage = "Última chance!";
        pt.clueTexts = List.of("Algum palpite?", "Olhe com atenção!", "Está quase pronto!");
        challenge.localized.put("pt-BR", pt);
        project.challenges.add(challenge);

        LocalizedContent enLoc = new LocalizedContent();
        enLoc.intro = "Let's Play!";
        enLoc.engagementMessage = "Did you get it right?";
        project.localized.put("en-US", enLoc);
        LocalizedContent ptLoc = new LocalizedContent();
        ptLoc.intro = "Vamos Brincar!";
        ptLoc.engagementMessage = "Você acertou?";
        project.localized.put("pt-BR", ptLoc);
        return project;
    }
}
